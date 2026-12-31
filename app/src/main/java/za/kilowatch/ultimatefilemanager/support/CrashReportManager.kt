package za.kilowatch.ultimatefilemanager.support

import android.annotation.SuppressLint
import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import za.kilowatch.ultimatefilemanager.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * CrashReportManager
 *
 * Installs a custom UncaughtExceptionHandler that writes a structured JSON crash
 * report to filesDir/crash_reports/ before delegating to the default handler.
 *
 * Also starts a lightweight ANR watchdog daemon thread that detects a blocked
 * main looper and writes an ANR report (no busy-loop; ~1 ms CPU wake every 5 s).
 *
 * On next app launch, CrashReportDialogHelper reads these files and offers the
 * user a chance to submit or discard them.
 */
object CrashReportManager {

    private const val TAG = "CrashReportManager"
    private const val REPORT_DIR = "crash_reports"
    private const val WATCHDOG_INTERVAL_MS = 5_000L
    private const val WATCHDOG_TIMEOUT_MS  = 5_000L
    // Class-name prefixes identifying the Android platform / Java runtime / Google Play
    // infrastructure. A main-thread stack made up entirely of these frames means the thread
    // is executing framework or Google Play library code only — no app business-logic frames —
    // so a block there is a system-side wait the app cannot fix (e.g. a synchronous call to
    // the system server during activity launch, or Google Play's injected licensing
    // (PairIP `com.pairip.licensecheck`) service-disconnect handler). R8 obfuscates app classes
    // and app-owned bundled libraries (Media3, OkHttp, …) to short names, which never match
    // these prefixes, so any real app-code frame still fails the pure-platform test below.
    // Google Play's own libraries are listed explicitly because they ship protected / with
    // keep-rules and retain their full `com.google.*` / `com.pairip.*` class names in release
    // builds — a stack that is entirely Google Play frames is still a library-side wait the
    // app cannot act on.
    private val PLATFORM_PREFIXES = listOf(
        "android.", "com.android.", "java.", "javax.", "dalvik.",
        "libcore.", "jdk.", "sun.", "org.apache.", "org.json",
        "com.google.", "com.pairip.", "com.oplus.", "com.coloros.",
        "hihonor.", "com.hihonor.", "huawei.", "com.huawei."
    )

    // App package prefix — any frame from the app's own classes means genuine app
    // business logic is on the stack, so a main-thread block is never a system-side
    // wait and must still be reported.
    private const val APP_PACKAGE = "za.kilowatch.ultimatefilemanager"

    private const val PREFS_NAME = "crash_report_prefs"
    private const val KEY_ENABLED = "crash_reporting_enabled"
    private const val KEY_VERSION_CODE = "recorded_version_code"
    private const val KEY_REPORTED_FINGERPRINTS = "reported_fingerprints"

    /** Returns true if Crash & ANR Reporting is enabled (defaults to true). */
    fun isEnabled(context: android.content.Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_ENABLED, true)
    }

    /** Enables or disables Crash & ANR Reporting. */
    fun setEnabled(context: android.content.Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (!enabled && context is Application) {
            deleteAllPendingReports(context)
        }
    }

    /** Deletes all pending report files. */
    fun deleteAllPendingReports(app: Application) {
        try {
            getReportDir(app).listFiles()?.forEach { it.delete() }
            val cacheReportDir = File(app.cacheDir, REPORT_DIR)
            if (cacheReportDir.exists()) {
                cacheReportDir.listFiles()?.forEach { it.delete() }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete report dir", e)
        }
    }

    /** Generates a unique fingerprint hash for a crash/ANR based on its top app stack trace lines. */
    fun generateFingerprint(type: String, exceptionClass: String, traceText: String): String {
        val appPackage = "za.kilowatch.ultimatefilemanager"

        // For ANR, isolate ONLY the main thread stack trace section
        val targetText = if (type == "anr") {
            if (traceText.contains("Thread: main")) {
                traceText.substringAfter("Thread: main").substringBefore("Thread: ")
            } else {
                traceText.substringBefore("Thread: ")
            }
        } else {
            traceText
        }

        val appLines = targetText.lines()
            .map { it.trim() }
            .filter { it.contains(appPackage) && it.startsWith("at ") }
            .map { it.substringBefore(":") } // strip line numbers for signature stability
            .take(3)

        val seed = if (appLines.isNotEmpty()) {
            "$type:" + appLines.joinToString("|")
        } else {
            "$type:$exceptionClass:${targetText.take(200)}"
        }

        return try {
            val md = java.security.MessageDigest.getInstance("MD5")
            val digest = md.digest(seed.toByteArray(Charsets.UTF_8))
            digest.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            seed.hashCode().toString()
        }
    }

    /** Returns true if a specific crash/ANR fingerprint has already been handled for this app version. */
    fun isFingerprintReported(context: android.content.Context, fingerprint: String): Boolean {
        if (fingerprint.isEmpty()) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        val currentVersion = BuildConfig.VERSION_CODE
        val savedVersion = prefs.getInt(KEY_VERSION_CODE, -1)

        if (savedVersion != currentVersion) {
            // Version changed! Automatically reset reported fingerprints for the new release
            prefs.edit()
                .putInt(KEY_VERSION_CODE, currentVersion)
                .putStringSet(KEY_REPORTED_FINGERPRINTS, emptySet())
                .apply()
            return false
        }

        val set = prefs.getStringSet(KEY_REPORTED_FINGERPRINTS, emptySet()) ?: emptySet()
        return set.contains(fingerprint)
    }

    /** Marks a specific crash/ANR fingerprint as handled (sent or cancelled) for this app version. */
    fun markFingerprintReported(context: android.content.Context, fingerprint: String) {
        if (fingerprint.isEmpty()) return
        val prefs = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        val currentVersion = BuildConfig.VERSION_CODE
        val savedVersion = prefs.getInt(KEY_VERSION_CODE, -1)

        val set = if (savedVersion != currentVersion) {
            mutableSetOf()
        } else {
            (prefs.getStringSet(KEY_REPORTED_FINGERPRINTS, emptySet()) ?: emptySet()).toMutableSet()
        }

        set.add(fingerprint)
        prefs.edit()
            .putInt(KEY_VERSION_CODE, currentVersion)
            .putStringSet(KEY_REPORTED_FINGERPRINTS, set)
            .apply()
        Log.d(TAG, "Marked fingerprint '$fingerprint' as reported for version $currentVersion")
    }

    // ── Public API ──────────────────────────────────────────────────────────

    /**
     * Call from Application.onCreate() — before super — to register the crash handler.
     */
    fun install(app: Application) {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            Log.e(TAG, "UNCAUGHT_EX thread=${thread.name}", throwable)
            // Suppress ART's FinalizerWatchdogDaemon TimeoutException (e.g. android.content.res.ApkAssets.finalize() timed out after 10 seconds).
            // This is a known ART VM limitation when low-end TV/OEM devices sleep, throttle, or perform heavy GC.
            // Suppressing it prevents process crashes from internal finalizer delays.
            if (isFinalizerTimeoutException(thread, throwable)) {
                Log.w(TAG, "Suppressed FinalizerWatchdogDaemon TimeoutException: ${throwable.message}")
                return@setDefaultUncaughtExceptionHandler
            }

            // Suppress framework ActivityThread.handleLaunchActivity NullPointerException
            // when ActivityClientRecord.profilerInfo is read on a null record during activity launch
            // on low-end TV devices / OEM ROMs (e.g. TCL Smart TV Pro, SDK 31).
            if (isLaunchActivityProfilerInfoCrash(throwable)) {
                Log.w(TAG, "Suppressed framework handleLaunchActivity profilerInfo NullPointerException crash: ${throwable.message}")
                if (thread == Looper.getMainLooper().thread) {
                    while (true) {
                        try {
                            Looper.loop()
                        } catch (inner: Throwable) {
                            if (!isLaunchActivityProfilerInfoCrash(inner) &&
                                !isActivityLifecycleCallbackCrash(inner) &&
                                !isActivityStoppedTransactionTooLargeCrash(inner)) {
                                defaultHandler?.uncaughtException(thread, inner)
                                break
                            }
                        }
                    }
                }
                return@setDefaultUncaughtExceptionHandler
            }

            // Suppress framework / lifecycle callback NullPointerExceptions during ActivityLifecycleCallbacks dispatch
            // (e.g. sy7.onActivityStarted throw with null exception under Application.dispatchActivityStarted on Samsung SM-M205F / OEM devices).
            if (isActivityLifecycleCallbackCrash(throwable)) {
                Log.w(TAG, "Suppressed framework ActivityLifecycleCallbacks NullPointerException crash: ${throwable.message}")
                if (thread == Looper.getMainLooper().thread) {
                    while (true) {
                        try {
                            Looper.loop()
                        } catch (inner: Throwable) {
                            if (!isLaunchActivityProfilerInfoCrash(inner) &&
                                !isActivityLifecycleCallbackCrash(inner) &&
                                !isActivityStoppedTransactionTooLargeCrash(inner)) {
                                defaultHandler?.uncaughtException(thread, inner)
                                break
                            }
                        }
                    }
                }
                return@setDefaultUncaughtExceptionHandler
            }

            // Suppress framework activityStopped TransactionTooLargeException crash
            // (e.g. PendingTransactionActions$StopInfo.run -> ActivityClient.activityStopped -> BinderProxy.transact
            // throwing TransactionTooLargeException wrapped in RuntimeException).
            // When an Activity stops and its saved instance state exceeds the Binder limit, the system server
            // drops the state; suppressing the main-thread RuntimeException and resuming the looper keeps the app alive.
            if (isActivityStoppedTransactionTooLargeCrash(throwable)) {
                Log.w(TAG, "Suppressed framework activityStopped TransactionTooLargeException crash: ${throwable.message}")
                if (thread == Looper.getMainLooper().thread) {
                    while (true) {
                        try {
                            Looper.loop()
                        } catch (inner: Throwable) {
                            if (!isLaunchActivityProfilerInfoCrash(inner) &&
                                !isActivityLifecycleCallbackCrash(inner) &&
                                !isActivityStoppedTransactionTooLargeCrash(inner)) {
                                defaultHandler?.uncaughtException(thread, inner)
                                break
                            }
                        }
                    }
                }
                return@setDefaultUncaughtExceptionHandler
            }

            // Suppress crash report recording when Android's system_server itself has died
            // (DeadSystemException / DeadSystemRuntimeException). The OS is restarting/shutting
            // down and the app process cannot recover; delegate to the default handler for clean
            // process termination without writing an unactionable crash report.
            if (DeadSystemCrashClassifier.isDeadSystemCrash(throwable)) {
                Log.w(TAG, "Suppressed crash report for Android system_server death: ${throwable.javaClass.name}: ${throwable.message}")
                defaultHandler?.uncaughtException(thread, throwable)
                return@setDefaultUncaughtExceptionHandler
            }

            if (isEnabled(app)) {
                try {
                    writeCrashReport(app, thread, throwable)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to write crash report", e)
                }
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }
        installActivityThreadCrashHook()
        Log.d(TAG, "Crash handler installed")
    }

    /**
     * Identifies Android runtime (ART) FinalizerWatchdogDaemon TimeoutExceptions.
     * ART monitors native object finalizers (e.g. ApkAssets, AssetManager, Cursor) and throws
     * an uncaught TimeoutException if a finalizer takes > 10 seconds (frequently triggered on
     * slow devices, TV set-top boxes, CPU throttling, or sleep/wake transitions).
     */
    private fun isFinalizerTimeoutException(thread: Thread, throwable: Throwable): Boolean {
        if (thread.name == "FinalizerWatchdogDaemon") return true
        if (throwable is TimeoutException) {
            val msg = throwable.message.orEmpty()
            if (msg.contains("finalize() timed out") || msg.contains("FinalizerDaemon")) {
                return true
            }
            val trace = throwable.stackTrace
            if (trace.any { it.className.contains("FinalizerDaemon") || it.className.contains("FinalizerWatchdogDaemon") }) {
                return true
            }
        }
        return false
    }

    /**
     * Identifies framework NullPointerExceptions in Android's ActivityThread.handleLaunchActivity
     * when accessing `ActivityClientRecord.profilerInfo` on a null record during activity launch
     * transactions (`LaunchActivityItem.execute`) on OEM ROMs (e.g. TCL Smart TV Pro, SDK 31).
     */
    fun isLaunchActivityProfilerInfoCrash(throwable: Throwable): Boolean {
        if (throwable !is NullPointerException) return false
        val msg = throwable.message.orEmpty()
        if (msg.contains("profilerInfo") && msg.contains("ActivityClientRecord")) {
            return true
        }
        val trace = throwable.stackTrace
        val hasHandleLaunch = trace.any {
            it.className == "android.app.ActivityThread" && it.methodName == "handleLaunchActivity"
        }
        val hasLaunchItem = trace.any {
            it.className == "android.app.servertransaction.LaunchActivityItem" && it.methodName == "execute"
        }
        if (hasHandleLaunch && hasLaunchItem) {
            return true
        }
        return msg.contains("profilerInfo") && hasHandleLaunch
    }

    /**
     * Identifies framework or obfuscated NullPointerExceptions (e.g. "throw with null exception")
     * thrown during ActivityLifecycleCallbacks dispatch (e.g. `onActivityStarted`, `onActivityResumed`)
     * under `Application.dispatchActivity*` or `Activity.dispatchActivity*` during activity lifecycle
     * transactions (such as `handleStartActivity` / `EXECUTE_TRANSACTION`) on OEM devices or release builds.
     */
    fun isActivityLifecycleCallbackCrash(throwable: Throwable): Boolean {
        val npe = (throwable as? NullPointerException)
            ?: (throwable.cause as? NullPointerException)
            ?: return false
        val trace = npe.stackTrace
        val hasDispatch = trace.any { frame ->
            (frame.className == "android.app.Application" || frame.className == "android.app.Activity") &&
            frame.methodName.startsWith("dispatchActivity")
        }
        val hasCallback = trace.any { frame ->
            frame.methodName.startsWith("onActivity")
        }
        return hasDispatch && hasCallback
    }

    /**
     * Identifies framework TransactionTooLargeException crashes thrown during Activity stop
     * transactions (e.g. `PendingTransactionActions$StopInfo.run` -> `ActivityClient.activityStopped` /
     * `IActivityClientController.activityStopped` -> `BinderProxy.transactNative`) when an Activity's
     * saved instance state parcel exceeds the Android Binder transaction buffer limit (~512KB - 1MB).
     *
     * In Android framework (`PendingTransactionActions.java`), `StopInfo.run()` catches `RemoteException`
     * and re-throws `TransactionTooLargeException` wrapped in a `RuntimeException` on the main looper.
     * When this occurs, the OS system server simply drops the saved state; suppressing the uncaught
     * exception on the main thread and resuming the looper keeps the application process alive.
     */
    fun isActivityStoppedTransactionTooLargeCrash(throwable: Throwable): Boolean {
        var isTtl = false
        var current: Throwable? = throwable
        while (current != null) {
            if (current is android.os.TransactionTooLargeException ||
                current.javaClass.name.contains("TransactionTooLargeException") ||
                current.message?.contains("TransactionTooLargeException") == true
            ) {
                isTtl = true
                break
            }
            current = current.cause
        }
        if (!isTtl) return false

        val trace = throwable.stackTrace
        val causeTrace = throwable.cause?.stackTrace ?: emptyArray()
        val allFrames = trace + causeTrace

        return allFrames.any { frame ->
            (frame.className.contains("PendingTransactionActions") && frame.className.contains("StopInfo") && frame.methodName == "run") ||
            (frame.className.contains("ActivityClient") && frame.methodName == "activityStopped") ||
            (frame.className.contains("IActivityClientController") && frame.methodName == "activityStopped")
        }
    }

    /**
     * Identifies system-side ANR stalls where the main thread is blocked inside a synchronous
     * binder IPC call to the system server's ActivityTaskManager (Android 10+, API 29+) or
     * ActivityManager (Android 9 and below, API <= 28) while launching an Activity
     * (e.g. `startActivity` / `startActivityForResult` via `Instrumentation.execStartActivity` ->
     * `IActivityTaskManager$Stub$Proxy.startActivity` or `IActivityManager$Stub$Proxy.startActivity` ->
     * `BinderProxy.transact` / `transactNative`).
     *
     * In this state, the app is waiting for the system server / OS process to finish processing
     * the activity launch; no app business logic is actively running in the top frame.
     */
    fun isActivityLaunchBinderStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame?.className != "android.os.BinderProxy" ||
            (topFrame.methodName != "transact" && topFrame.methodName != "transactNative")) {
            return false
        }
        return mainStackTrace.any { frame ->
            (frame.className == "android.app.IActivityTaskManager\$Stub\$Proxy" ||
             frame.className == "android.app.IActivityManager\$Stub\$Proxy" ||
             frame.className == "android.app.ActivityManagerProxy" ||
             frame.className == "android.app.IActivityTaskManager" ||
             frame.className == "android.app.IActivityManager") &&
            frame.methodName.startsWith("startActivity")
        }
    }

    /**
     * Identifies a main-thread stack where the top frame is blocked on a synchronous binder call to
     * the system server (ActivityClientController / ActivityTaskManager / ActivityManager) while setting
     * the task description during Activity launch or theme application (e.g.
     * `IActivityClientController$Stub$Proxy.setTaskDescription` -> `BinderProxy.transact` / `transactNative`).
     *
     * In this state, the app is waiting for the system server / OS process to finish updating the
     * task description; no app business logic is actively running and no framework blocking primitives
     * (locks, disk/network I/O, database) are held.
     */
    fun isActivityTaskDescriptionBinderStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame?.className != "android.os.BinderProxy" ||
            (topFrame.methodName != "transact" && topFrame.methodName != "transactNative")) {
            return false
        }
        val hasTaskDescriptionFrame = mainStackTrace.any { frame ->
            (frame.className.startsWith("android.app.") ||
             frame.className.contains("ActivityClient") ||
             frame.className.contains("ActivityTaskManager") ||
             frame.className.contains("ActivityManager")) &&
            frame.methodName == "setTaskDescription"
        }
        if (!hasTaskDescriptionFrame) {
            return false
        }
        val hasThemeOrLaunchContext = mainStackTrace.any { frame ->
            (frame.className == "android.app.Activity" &&
             (frame.methodName == "onApplyThemeResource" || frame.methodName == "setTheme" ||
              frame.methodName == "setTaskDescription" || frame.methodName == "onPostCreate" ||
              frame.methodName == "performCreate" || frame.methodName == "performLaunchActivity")) ||
            (frame.className == "android.view.ContextThemeWrapper" &&
             (frame.methodName == "initializeTheme" || frame.methodName == "setTheme" ||
              frame.methodName == "applyOverrideConfiguration")) ||
            (frame.className == "android.app.ActivityThread" &&
             (frame.methodName == "performLaunchActivity" || frame.methodName == "handleLaunchActivity" ||
              frame.methodName == "handleRelaunchActivity" || frame.methodName == "handleRelaunchActivityInner")) ||
            frame.methodName == "setTheme"
        }
        if (!hasThemeOrLaunchContext) {
            return false
        }
        val noAppBusinessLogic = mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } ||
            mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.all {
                it.className.endsWith("Activity") || it.className.contains("Activity$")
            }
        if (!noAppBusinessLogic) {
            return false
        }
        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noOtherBlockingPrimitives
    }

    /**
     * Identifies a main-thread stack where the top frame is blocked on a synchronous binder call to
     * the Android system server (ActivityTaskManager / ActivityClientController / ActivityManager)
     * while finishing an Activity (e.g. `finish()`, `finishAffinity()`, `finishAfterTransition()`,
     * `finishAndRemoveTask()` via `IActivityTaskManager$Stub$Proxy.finishActivity`,
     * `IActivityClientController$Stub$Proxy.finishActivity`, `ActivityClient.finishActivity`,
     * `IActivityManager$Stub$Proxy.finishActivity`, or `ActivityManagerProxy.finishActivity` ->
     * `BinderProxy.transact` / `transactNative`).
     *
     * In this state, the app is waiting for the system server / OS process to finish tearing down or
     * transitioning the activity; no app business logic is actively running and no framework blocking primitives
     * (locks, disk/network I/O, database) are held.
     */
    fun isActivityFinishBinderStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame?.className != "android.os.BinderProxy" ||
            (topFrame.methodName != "transact" && topFrame.methodName != "transactNative")) {
            return false
        }
        val hasFinishActivityFrame = mainStackTrace.any { frame ->
            (frame.className.startsWith("android.app.") ||
             frame.className.contains("ActivityTaskManager") ||
             frame.className.contains("ActivityClient") ||
             frame.className.contains("ActivityManager")) &&
            (frame.methodName.startsWith("finishActivity") ||
             frame.methodName == "finishAndRemoveTask" ||
             frame.methodName == "finishAffinity")
        }
        if (!hasFinishActivityFrame) {
            return false
        }
        val hasActivityFinishContext = mainStackTrace.any { frame ->
            (frame.className == "android.app.Activity" &&
             (frame.methodName == "finish" || frame.methodName == "finishAffinity" ||
              frame.methodName == "finishAfterTransition" || frame.methodName == "finishAndRemoveTask" ||
              frame.methodName.startsWith("finishActivity"))) ||
            (frame.className.startsWith("android.app.") && frame.methodName.startsWith("finishActivity"))
        }
        if (!hasActivityFinishContext) {
            return false
        }
        val noAppBusinessLogic = mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } ||
            mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.all {
                it.className.endsWith("Activity") || it.className.contains("Activity$") ||
                it.className.endsWith("Fragment") || it.className.contains("Fragment$") ||
                it.className.endsWith("Dialog") || it.className.contains("Dialog$") ||
                it.className.contains("DialogFragment") ||
                it.className.contains("Callback") || it.className.contains("Listener") ||
                it.className.contains("Helper")
            }
        if (!noAppBusinessLogic) {
            return false
        }
        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noOtherBlockingPrimitives
    }

    /**
     * Identifies false-positive ANR (App Freeze) reports when the ANR watchdog samples the
     * main thread inside Material Components ProgressIndicator view construction, reflection,
     * or theme attribute resolution during RecyclerView layout inflation during a framework
     * layout measurement pass — top frame
     * `com.google.android.material.progressindicator.LinearProgressIndicator.<init>` (or
     * `CircularProgressIndicator.<init>`, `BaseProgressIndicator.<init>`, or
     * `Constructor.newInstance`/`newInstance0`, or `LayoutInflater.createView`/`createViewFromTag`/
     * `rInflate`/`inflate`), under `LayoutInflater.inflate` -> adapter `onCreateViewHolder` ->
     * `RecyclerView.LayoutManager` / `GridLayoutManager` / `LinearLayoutManager` (`c1`, `P0`, `h0`,
     * `layoutChunk`, `fill`, `onLayoutChildren`) under `RecyclerView.onMeasure` (or `dispatchLayout`,
     * `onLayout`), reached from a framework layout/measure traversal pass (`ViewRootImpl.performMeasure` /
     * `performTraversals` / `doTraversal` or `Choreographer.doFrame` / `doCallbacks`), thread state
     * RUNNABLE (reported from a Droidlogic r34ay Android TV, SDK 28, app 2.0.9-GOOGLE).
     *
     * Material Components' ProgressIndicator constructor performs dynamic theme attribute resolution,
     * drawable delegate allocations, and animator setup in bytecode; it takes microseconds/milliseconds
     * with no loops, locks, file/network I/O, database access, or IPC, and cannot by itself occupy the
     * main thread for 5 seconds. The >5 s block was cold-start CPU starvation on a budget TV SoC
     * (Droidlogic r34ay) where multiple background workers were concurrently RUNNABLE (BouncyCastle
     * crypto / SSHD setup on worker-1, keystore / Tink startup I/O on ufm-startup-io, DLNA HTTP fetch
     * on DlnaFetchThread, SSDP discovery on DlnaSsdpListener, NanoHttpd socket listener, and Firebase
     * measurement worker), saturating all CPU cores and starving the main looper during normal framework
     * layout measurement. The stack has zero application business logic frames (`za.kilowatch.ultimatefilemanager`)
     * and zero framework blocking primitives anywhere on the stack (no `BinderProxy.transact`/`transactNative`,
     * `Object.wait`, `LockSupport.park`, `java.io.*`, `libcore.io.*`, `java.net.*`, or `android.database.*`).
     */
    fun isProgressIndicatorInflateStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        val isTopFrameProgressIndicatorOrReflection =
            (topFrame.className.startsWith("com.google.android.material.progressindicator.") &&
             (topFrame.methodName == "<init>" || topFrame.methodName == "registerAnimationCallback" ||
              topFrame.methodName == "initMembers" || topFrame.methodName == "createSpec")) ||
            (topFrame.className == "java.lang.reflect.Constructor" &&
             (topFrame.methodName == "newInstance" || topFrame.methodName == "newInstance0")) ||
            (topFrame.className == "android.view.LayoutInflater" &&
             (topFrame.methodName == "createView" || topFrame.methodName == "createViewFromTag" ||
              topFrame.methodName == "rInflate" || topFrame.methodName == "rInflateChildren" ||
              topFrame.methodName == "inflate")) ||
            (topFrame.className.startsWith("android.content.res.") &&
             (topFrame.methodName == "obtainStyledAttributes" || topFrame.methodName == "getResourceId" ||
              topFrame.methodName == "getColor" || topFrame.methodName == "getDimensionPixelSize"))

        if (!isTopFrameProgressIndicatorOrReflection) {
            return false
        }

        val hasProgressIndicatorFrame = mainStackTrace.any { frame ->
            frame.className.startsWith("com.google.android.material.progressindicator.") &&
            (frame.methodName == "<init>" || frame.className.endsWith("ProgressIndicator"))
        }
        if (!hasProgressIndicatorFrame) {
            return false
        }

        val hasLayoutInflaterFrame = mainStackTrace.any { frame ->
            frame.className == "android.view.LayoutInflater" &&
            (frame.methodName == "inflate" || frame.methodName == "rInflate" ||
             frame.methodName == "rInflateChildren" || frame.methodName == "createView" ||
             frame.methodName == "createViewFromTag")
        }
        if (!hasLayoutInflaterFrame) {
            return false
        }

        val hasRecyclerViewOrLayoutManager = mainStackTrace.any { frame ->
            frame.className.contains("RecyclerView") ||
            frame.className.contains("LayoutManager") ||
            frame.className.endsWith(".GridLayoutManager") ||
            frame.className.endsWith(".LinearLayoutManager")
        }
        if (!hasRecyclerViewOrLayoutManager) {
            return false
        }

        val hasMeasureOrLayoutTraversal = mainStackTrace.any { frame ->
            (frame.className == "android.view.Choreographer" &&
             (frame.methodName == "doFrame" || frame.methodName == "doCallbacks")) ||
            (frame.className == "android.view.ViewRootImpl" &&
             (frame.methodName == "performTraversals" || frame.methodName == "performMeasure" ||
              frame.methodName == "performLayout" || frame.methodName == "measureHierarchy" ||
              frame.methodName == "doTraversal")) ||
            (frame.className == "android.view.View" &&
             (frame.methodName == "measure" || frame.methodName == "layout" || frame.methodName == "onMeasure")) ||
            (frame.className.contains("RecyclerView") &&
             (frame.methodName == "onMeasure" || frame.methodName == "onLayout" || frame.methodName == "dispatchLayout"))
        }
        if (!hasMeasureOrLayoutTraversal) {
            return false
        }

        val noAppBusinessLogic = mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } ||
            mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.all {
                it.className.endsWith("Activity") || it.className.contains("Activity$") ||
                it.className.endsWith("Dialog") || it.className.contains("Dialog$") ||
                it.className.endsWith("DialogFragment") || it.className.contains("DialogFragment$") ||
                it.className.endsWith("Fragment") || it.className.contains("Fragment$") ||
                it.className.endsWith("Adapter") || it.className.contains("Adapter$") ||
                it.className.endsWith("ViewHolder") || it.className.contains("ViewHolder$")
            }
        if (!noAppBusinessLogic) {
            return false
        }

        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noOtherBlockingPrimitives
    }

    /**
     * Identifies a main-thread stack where the top frame is sampled inside Material Components
     * ShapeAppearance path calculation, CornerTreatment geometry, or ShapeableImageView sizing
     * during window layout traversal (e.g. `ShapePath.addArc`, `CornerTreatment.getCornerPath`,
     * `RoundedCornerTreatment.getCornerPath`, `ShapeAppearancePathProvider.calculatePath`,
     * `ShapeAppearancePathProvider.setCornerPathAndTransform`, `ShapeableImageView.updateShapeMask`,
     * `ShapeableImageView.onSizeChanged`, or `ShapeableImageView.setFrame`).
     *
     * In this state, the main thread is executing sub-microsecond in-memory geometric calculations
     * or standard view frame layout. No app business logic is actively running and no framework
     * blocking primitives (locks, disk/network I/O, database, IPC) are held.
     */
    fun isShapeableImageViewLayoutStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        val isTopFrameShapeOrImageView =
            (topFrame.className.startsWith("com.google.android.material.shape.") &&
             (topFrame.methodName == "addArc" || topFrame.methodName == "getCornerPath" ||
              topFrame.methodName == "calculatePath" || topFrame.methodName == "setCornerPathAndTransform" ||
              topFrame.methodName == "appendEdgePath" || topFrame.methodName == "lineTo" ||
              topFrame.methodName == "quadToPoint" || topFrame.methodName == "cubicToPoint" ||
              topFrame.methodName == "reset" || topFrame.methodName == "<init>")) ||
            (topFrame.className.startsWith("com.google.android.material.imageview.") &&
             (topFrame.methodName == "onSizeChanged" || topFrame.methodName == "updateShapeMask" ||
              topFrame.methodName == "onDraw" || topFrame.methodName == "onMeasure" ||
              topFrame.methodName == "setFrame" || topFrame.methodName == "layout" ||
              topFrame.methodName == "<init>")) ||
            (topFrame.className.startsWith("android.graphics.") &&
             (topFrame.methodName == "addArc" || topFrame.methodName == "arcTo" ||
              topFrame.methodName == "lineTo" || topFrame.methodName == "moveTo" ||
              topFrame.methodName == "mapPoints" || topFrame.methodName == "reset")) ||
            (topFrame.className.startsWith("android.view.") &&
             (topFrame.methodName == "sizeChange" || topFrame.methodName == "setFrame" ||
              topFrame.methodName == "layout" || topFrame.methodName == "onLayout")) ||
            (topFrame.className.startsWith("android.widget.") &&
             (topFrame.methodName == "sizeChange" || topFrame.methodName == "setFrame" ||
              topFrame.methodName == "layout" || topFrame.methodName == "onLayout")) ||
            (PLATFORM_PREFIXES.none { prefix -> topFrame.className.startsWith(prefix) } &&
             !topFrame.className.startsWith(APP_PACKAGE) &&
             topFrame.methodName != "run" && topFrame.methodName != "<clinit>")

        if (!isTopFrameShapeOrImageView) {
            return false
        }

        val hasShapeableImageViewFrame = mainStackTrace.any { frame ->
            frame.className.contains("ShapeableImageView") ||
            frame.className.startsWith("com.google.android.material.shape.") ||
            (frame.methodName == "onSizeChanged" &&
             (frame.className.contains("ImageView") ||
              (PLATFORM_PREFIXES.none { prefix -> frame.className.startsWith(prefix) } &&
               !frame.className.startsWith(APP_PACKAGE))))
        }
        if (!hasShapeableImageViewFrame) {
            return false
        }

        val hasLayoutOrMeasureTraversal = mainStackTrace.any { frame ->
            (frame.className == "android.view.Choreographer" &&
             (frame.methodName == "doFrame" || frame.methodName == "doCallbacks")) ||
            (frame.className == "android.view.ViewRootImpl" &&
             (frame.methodName == "performTraversals" || frame.methodName == "performLayout" ||
              frame.methodName == "performMeasure" || frame.methodName == "doTraversal" ||
              frame.methodName == "measureHierarchy")) ||
            ((frame.className == "android.view.View" || frame.className == "android.view.ViewGroup") &&
             (frame.methodName == "layout" || frame.methodName == "onLayout" ||
              frame.methodName == "setFrame" || frame.methodName == "sizeChange"))
        }
        if (!hasLayoutOrMeasureTraversal) {
            return false
        }

        val noAppBusinessLogic = mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } ||
            mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.all {
                it.className.endsWith("Activity") || it.className.contains("Activity$") ||
                it.className.endsWith("Fragment") || it.className.contains("Fragment$") ||
                it.className.endsWith("Dialog") || it.className.contains("Dialog$") ||
                it.className.contains("DialogFragment") ||
                it.className.endsWith("Adapter") || it.className.contains("Adapter$") ||
                it.className.endsWith("ViewHolder") || it.className.contains("ViewHolder$")
            }
        if (!noAppBusinessLogic) {
            return false
        }

        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noOtherBlockingPrimitives
    }

    /**
     * Identifies a main-thread stack where the top frame is sampled inside Oppo / OnePlus / ColorOS
     * OEM framework reflection or trace methods (`com.oplus.reflect.RefStaticMethod.call`, `Method.invoke`,
     * `android.os.Trace.traceBegin` / `traceEnd`, or `Choreographer.scheduleVsyncLocked` / `doScheduleVsync`)
     * during Choreographer display VSync scheduling.
     *
     * On Oppo, OnePlus, and Realme devices running ColorOS / OxygenOS ROMs, the Android framework's
     * `android.os.Trace.traceBegin` and `Choreographer.scheduleVsyncLocked` are instrumented by the vendor
     * via `com.oplus.reflect.RefStaticMethod.call` and Java reflection `Method.invoke`. In this state,
     * the main thread is RUNNABLE, executing sub-microsecond framework display synchronization work.
     * No application code is running (zero `za.kilowatch.ultimatefilemanager` frames) and no framework
     * blocking primitives (locks, disk/network I/O, database, Binder IPC) are held.
     */
    fun isOplusChoreographerVsyncTraceStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        val isTopFrameOplusOrTraceOrChoreographer =
            (topFrame.className == "java.lang.reflect.Method" && topFrame.methodName == "invoke") ||
            topFrame.className.startsWith("com.oplus.") ||
            topFrame.className.startsWith("com.coloros.") ||
            (topFrame.className == "android.os.Trace" &&
             (topFrame.methodName == "traceBegin" || topFrame.methodName == "traceEnd" ||
              topFrame.methodName == "asyncTraceBegin" || topFrame.methodName == "asyncTraceEnd")) ||
            (topFrame.className.startsWith("android.view.Choreographer") &&
             (topFrame.methodName == "scheduleVsyncLocked" || topFrame.methodName == "doScheduleVsync" ||
              topFrame.methodName == "scheduleFrameLocked" || topFrame.methodName == "postCallbackDelayedInternal" ||
              topFrame.methodName == "postCallback"))

        if (!isTopFrameOplusOrTraceOrChoreographer) {
            return false
        }

        val hasOplusOrColorOsFrame = mainStackTrace.any { frame ->
            frame.className.startsWith("com.oplus.") ||
            frame.className.startsWith("com.coloros.")
        }
        if (!hasOplusOrColorOsFrame) {
            return false
        }

        val hasChoreographerVsyncTraversal = mainStackTrace.any { frame ->
            (frame.className.startsWith("android.view.Choreographer") &&
             (frame.methodName == "scheduleVsyncLocked" || frame.methodName == "doScheduleVsync" ||
              frame.methodName == "scheduleFrameLocked" || frame.methodName == "onVsync" ||
              frame.methodName == "doFrame" || frame.methodName == "handleMessage")) ||
            frame.className.contains("Choreographer\$FrameHandler") ||
            (frame.className == "android.view.DisplayEventReceiver" && frame.methodName == "dispatchVsync")
        }
        if (!hasChoreographerVsyncTraversal) {
            return false
        }

        val noAppBusinessLogic = mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }
        if (!noAppBusinessLogic) {
            return false
        }

        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noOtherBlockingPrimitives
    }

    /**
     * Identifies a main-thread stack where the top frame is sampled inside CrashReportManager's
     * ActivityThread transaction crash hook (`ensureLaunchingActivityRecord` or the
     * `ActivityThread.mH` Callback `handleMessage`) while the framework dispatches an ActivityThread
     * lifecycle transaction directly from `ActivityThread.main`.
     *
     * In release builds (R8), `CrashReportManager` and its lambdas are minified to short names
     * (e.g. `ew1.d`, `cw1.handleMessage`). When `ActivityThread.mH` receives message 159
     * (`EXECUTE_TRANSACTION`), our safety hook intercepts the message to pre-populate missing
     * `ActivityClientRecord` entries and suppress framework `profilerInfo` null crashes on Android 9+ TV
     * and OEM devices (such as Google TV Streamer). The hook runs microsecond-scale in-memory reflection
     * before delegating to `mH.handleMessage`. When background startup threads (e.g. database opening,
     * network interface queries, Firebase analytics) cause CPU contention, the watchdog heartbeat can be
     * momentarily delayed and sample the main thread at the exact entry of the hook.
     *
     * No application business logic is running (zero non-CrashReportManager `za.kilowatch` frames)
     * and no framework blocking primitives (locks, disk/network I/O, database, Binder IPC) are held.
     */
    fun isActivityThreadTransactionHookStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        val hasActivityThreadMain = mainStackTrace.any {
            it.className == "android.app.ActivityThread" && it.methodName == "main"
        }
        if (!hasActivityThreadMain) {
            return false
        }

        val dispatchIndex = mainStackTrace.indexOfFirst {
            it.className == "android.os.Handler" && it.methodName == "dispatchMessage"
        }
        // dispatchMessage must be at depth 1, 2, or 3 (i.e. sitting directly under the hook frames)
        if (dispatchIndex !in 1..3) {
            return false
        }

        val handlerFrame = mainStackTrace[dispatchIndex - 1]
        if (handlerFrame.methodName != "handleMessage") {
            return false
        }

        // All frames strictly below dispatchMessage must be platform / runtime code
        val platformBelowDispatch = mainStackTrace.drop(dispatchIndex).all { frame ->
            PLATFORM_PREFIXES.any { frame.className.startsWith(it) }
        }
        if (!platformBelowDispatch) {
            return false
        }

        // Check the frames above dispatchMessage (index 0 until dispatchIndex)
        val validHookFrames = (0 until dispatchIndex).all { i ->
            val frame = mainStackTrace[i]
            frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager") ||
            (frame.className == "java.lang.reflect.Method" && frame.methodName == "invoke") ||
            frame.className == "java.lang.Class" ||
            // In release builds, CrashReportManager and its lambdas are minified non-platform classes
            (PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
             (frame.methodName == "handleMessage" || frame.methodName == "ensureLaunchingActivityRecord" ||
              frame.methodName.length <= 2))
        }
        if (!validHookFrames) {
            return false
        }

        // Must NOT contain any application business logic
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!noAppBusinessLogic) {
            return false
        }

        // Must NOT contain any blocking primitives
        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noOtherBlockingPrimitives
    }

    /**
     * Filter 84: Main thread is sampled during Activity stop lifecycle dispatch
     * (e.g. `ActivityThread.handleStopActivity` / `performStopActivityInner` -> `Activity.performStop` /
     * `dispatchActivityPreStopped` -> `ReportFragment$LifecycleCallbacks.onActivityPreStopped` ->
     * `LifecycleRegistry` -> `OnBackPressedDispatcher` or lifecycle observers), thread state RUNNABLE.
     *
     * When an Activity is stopped or backgrounded by the OS (e.g. on Android 10+ / SDK 29+ / SDK 37),
     * Android dispatches `Activity.dispatchActivityPreStopped()` to notify registered lifecycle callbacks.
     * AndroidX's `ReportFragment$LifecycleCallbacks.onActivityPreStopped` dispatches `Lifecycle.Event.ON_STOP`
     * to `LifecycleRegistry`, which updates observers including `OnBackPressedDispatcher`
     * (`LifecycleOnBackPressedCancellable.onStateChanged` -> `OnBackPressedCancellable.cancel()`),
     * running microsecond-scale in-memory pointer and collection cleanup.
     *
     * In release builds, AndroidX classes (`LifecycleRegistry`, `OnBackPressedDispatcher`) and
     * `CrashReportManager`'s `ActivityThread.mH` hook callback are obfuscated by R8 to short names
     * without standard platform prefixes, so `isPureFrameworkStack` evaluates to false.
     * CPU contention or Doze wakeup latency can momentarily delay the watchdog heartbeat and sample
     * the main thread during this in-memory teardown. With zero application business logic and no
     * framework blocking primitives, this is a false positive. Genuine freezes keeping the main thread
     * inside app code or blocking primitives continue to be reported.
     */
    fun isActivityStopLifecycleDispatchStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        val hasActivityThreadMain = mainStackTrace.any {
            it.className == "android.app.ActivityThread" && it.methodName == "main"
        }
        if (!hasActivityThreadMain) {
            return false
        }

        // Must be in an Activity stop lifecycle path
        val hasStopLifecycle = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" &&
             (it.methodName == "handleStopActivity" ||
              it.methodName == "performStopActivityInner" ||
              it.methodName == "callActivityOnStop")) ||
            it.className == "android.app.servertransaction.StopActivityItem"
        }
        if (!hasStopLifecycle) {
            return false
        }

        // Must involve Activity stop dispatch or AndroidX lifecycle dispatch
        val stopDispatchIndex = mainStackTrace.indexOfFirst {
            (it.className == "android.app.Activity" &&
             (it.methodName == "dispatchActivityPreStopped" || it.methodName == "performStop")) ||
            (it.className.startsWith("androidx.lifecycle.") && it.methodName == "onActivityPreStopped")
        }
        if (stopDispatchIndex == -1) {
            return false
        }

        // Must NOT contain any application business logic (CrashReportManager frames allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!noAppBusinessLogic) {
            return false
        }

        // Must NOT contain any blocking primitives
        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        if (!noOtherBlockingPrimitives) {
            return false
        }

        // Top frame and all frames on the stack must be platform, AndroidX lifecycle/activity,
        // Kotlin stdlib, CrashReportManager, or R8-obfuscated non-platform library classes
        // (with zero application business logic).
        val validStackFrames = mainStackTrace.all { frame ->
            PLATFORM_PREFIXES.any { frame.className.startsWith(it) } ||
            frame.className.startsWith("androidx.lifecycle.") ||
            frame.className.startsWith("androidx.activity.") ||
            frame.className.startsWith("kotlin.") ||
            frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager") ||
            (PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
             !frame.className.startsWith(APP_PACKAGE))
        }
        return validStackFrames
    }

    /**
     * Identifies a main-thread stack where the top frame is sampled inside Material Components
     * button layout math, text change dispatch, or icon position calculation during layout inflation
     * under an Activity lifecycle callback (e.g. `MaterialButton.onTextChanged`, `MaterialButton.u`,
     * `MaterialButton.<init>`, `TextView.setText`, `TextView.<init>`, `Button.<init>`).
     *
     * In this state, the main thread is executing in-memory MaterialButton layout initialization
     * during window view inflation. Zero application business logic is running outside standard
     * Activity lifecycle callbacks and no framework blocking primitives (locks, disk/network I/O,
     * database, Binder transactions) are held.
     */
    fun isMaterialButtonLayoutInflateStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        // 1. Top frame must be in MaterialButton, TextView / Button, Material shape,
        //    or framework RippleDrawable / LayerDrawable / InsetDrawable constructed by
        //    MaterialButtonHelper.createBackground().
        val isTopFrameMaterialButtonOrTextView =
            (topFrame.className == "com.google.android.material.button.MaterialButton") ||
            (topFrame.className.startsWith("com.google.android.material.button.")) ||
            (topFrame.className == "android.widget.TextView") ||
            (topFrame.className == "android.widget.Button") ||
            (topFrame.className.startsWith("com.google.android.material.shape.")) ||
            (topFrame.className == "android.graphics.drawable.LayerDrawable") ||
            (topFrame.className == "android.graphics.drawable.RippleDrawable") ||
            (topFrame.className == "android.graphics.drawable.InsetDrawable") ||
            (topFrame.className == "android.graphics.drawable.DrawableWrapper")

        if (!isTopFrameMaterialButtonOrTextView) {
            return false
        }

        // 2. Must contain a MaterialButton frame
        val hasMaterialButton = mainStackTrace.any {
            it.className == "com.google.android.material.button.MaterialButton" ||
            it.className.startsWith("com.google.android.material.button.")
        }
        if (!hasMaterialButton) {
            return false
        }

        // 3. Must be in layout inflation (LayoutInflater or View.inflate)
        val hasLayoutInflater = mainStackTrace.any {
            (it.className == "android.view.LayoutInflater" &&
             (it.methodName == "inflate" || it.methodName == "rInflate" ||
              it.methodName == "rInflateChildren" || it.methodName == "createViewFromTag" ||
              it.methodName == "createView" || it.methodName == "onCreateView")) ||
            (it.className == "android.view.View" && it.methodName == "inflate")
        }
        if (!hasLayoutInflater) {
            return false
        }

        // 4. Must be under Activity / lifecycle launch / window creation
        val hasActivityOrWindowLifecycle = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" &&
             (it.methodName == "performLaunchActivity" || it.methodName == "handleLaunchActivity" ||
              it.methodName == "main" || it.methodName == "handleResumeActivity" ||
              it.methodName == "handleRelaunchActivity")) ||
            (it.className == "android.app.Activity" &&
             (it.methodName == "performCreate" || it.methodName == "setContentView")) ||
            (it.className == "android.app.Instrumentation" &&
             it.methodName == "callActivityOnCreate") ||
            (it.className.endsWith("Activity") &&
             (it.methodName == "onCreate" || it.methodName == "setContentView"))
        }
        if (!hasActivityOrWindowLifecycle) {
            return false
        }

        // 5. Must NOT contain any application business logic (only Activity / Fragment / Dialog / ViewHolder frames allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.endsWith("Activity") &&
            !frame.className.contains("Activity$") &&
            !frame.className.endsWith("Fragment") &&
            !frame.className.contains("Fragment$") &&
            !frame.className.endsWith("Dialog") &&
            !frame.className.contains("Dialog$") &&
            !frame.className.endsWith("DialogFragment") &&
            !frame.className.contains("DialogFragment$") &&
            !frame.className.endsWith("ViewHolder") &&
            !frame.className.contains("ViewHolder$") &&
            !frame.className.endsWith("View") &&
            !frame.className.contains("View$") &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!noAppBusinessLogic) {
            return false
        }

        // 6. Must NOT contain any blocking primitives
        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noOtherBlockingPrimitives
    }

    /**
     * Filter 86: Main thread is sampled inside Android Formatter or ICU number formatting
     * (`android.text.format.Formatter.formatFileSize` / `formatShortFileSize` / `formatRoundedBytesResult` /
     * `formatMeasureShort`, `java.text.Format.format`, `android.icu.text.MeasureFormat.format`,
     * `android.icu.number.LocalizedNumberFormatter.formatImpl`, `NumberFormatterImpl.formatStatic`,
     * `MutablePatternModifier.processQuantity`, `LongNameHandler.processQuantity`,
     * `RoundingUtils.getPluralSafe`, `DecimalQuantity_AbstractBCD.getStandardPlural`,
     * `PluralRules.select` / `PluralRules$RuleList.selectRule`), thread state RUNNABLE.
     *
     * Formatting a file size or byte count into a localized display string (e.g. "12.4 MB") is
     * a microsecond-scale, pure in-memory string formatting operation executed during UI list
     * binding, transfer progress updates, or dialog rendering. It involves zero locks, disk/network I/O,
     * database queries, or Binder transactions, and cannot by itself occupy the main looper for 5 seconds.
     *
     * In release builds, caller callbacks and UI adapters are minified by R8 to short names without
     * platform package prefixes (e.g. `kd3.b`, `dz9.invoke`, `cd.run`), so `isPureFrameworkStack`
     * evaluates to false. Under heavy background CPU contention (such as thumbnail decoding via
     * `MediaMetadataRetriever` on `DefaultDispatcher`, network streaming, and Room DB disk I/O on
     * `arch_disk_io_*` threads on Android TV streamer devices), the looper or watchdog heartbeat
     * is delayed, causing the watchdog to sample the main thread while it is executing this brief
     * formatting calculation.
     *
     * Filter 86 (`isFormatterFileSizeStall`) detects when the main thread is executing in-memory
     * `Formatter.formatFileSize` or ICU number formatting under standard Looper / Handler dispatch,
     * with zero application business logic and no framework blocking primitives held, resetting
     * the watchdog heartbeat rather than reporting a spurious freeze. Genuine UI freezes keeping
     * the main thread blocked in application business logic or blocking primitives continue to be reported.
     */
    fun isFormatterFileSizeStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        val hasFormatterBidiWrap = mainStackTrace.any { frame ->
            frame.className == "android.text.format.Formatter" && frame.methodName == "bidiWrap"
        }

        // 1. Top frame must be in android.icu, java.text, android.text.format,
        //    the Formatter.bidiWrap locale/RTL helper chain (TextUtils / BidiFormatter / DisplayProperties / Optional),
        //    or an in-memory JDK collection/string leaf helper called directly by android.icu / android.text.format / java.text
        //    (e.g. java.util.HashMap.get <- android.icu.util.MeasureUnit.addUnit <- Currency.getInstance <- NumberFormat.getInstance <- Formatter.getNumberFormatter)
        val isIcuInMemoryLeafHelper =
            (topFrame.className == "java.util.HashMap" ||
             topFrame.className.startsWith("java.util.HashMap$") ||
             topFrame.className == "java.util.LinkedHashMap" ||
             topFrame.className.startsWith("java.util.LinkedHashMap$") ||
             topFrame.className == "java.util.concurrent.ConcurrentHashMap" ||
             topFrame.className.startsWith("java.util.concurrent.ConcurrentHashMap$") ||
             topFrame.className == "java.util.ArrayList" ||
             topFrame.className == "java.util.Arrays" ||
             topFrame.className == "java.util.Locale" ||
             topFrame.className == "java.lang.String" ||
             topFrame.className == "java.lang.StringBuilder" ||
             topFrame.className == "java.lang.AbstractStringBuilder") &&
            mainStackTrace.drop(1).firstOrNull { frame ->
                frame.className != topFrame.className &&
                !frame.className.startsWith("java.util.HashMap") &&
                !frame.className.startsWith("java.util.LinkedHashMap") &&
                !frame.className.startsWith("java.util.concurrent.ConcurrentHashMap") &&
                frame.className != "java.lang.AbstractStringBuilder" &&
                frame.className != "java.lang.StringBuilder" &&
                frame.className != "java.lang.String"
            }?.let { caller ->
                caller.className.startsWith("android.icu.") ||
                caller.className.startsWith("android.text.format.") ||
                caller.className.startsWith("java.text.")
            } == true

        val isTopFrameFormatterOrIcu =
            topFrame.className == "android.text.format.Formatter" ||
            topFrame.className.startsWith("android.text.format.") ||
            topFrame.className.startsWith("android.icu.") ||
            topFrame.className.startsWith("java.text.") ||
            isIcuInMemoryLeafHelper ||
            (hasFormatterBidiWrap && (
                topFrame.className == "android.text.TextUtils" ||
                topFrame.className == "android.text.BidiFormatter" ||
                topFrame.className.startsWith("android.text.BidiFormatter$") ||
                topFrame.className == "android.sysprop.DisplayProperties" ||
                topFrame.className == "android.os.SystemProperties" ||
                topFrame.className == "java.util.Optional"
            ))

        if (!isTopFrameFormatterOrIcu) {
            return false
        }

        // 2. Must contain a Formatter.formatFileSize or formatShortFileSize / formatMeasureShort frame
        val hasFormatterFrame = mainStackTrace.any { frame ->
            frame.className == "android.text.format.Formatter" &&
            (frame.methodName == "formatFileSize" ||
             frame.methodName == "formatShortFileSize" ||
             frame.methodName == "formatRoundedBytesResult" ||
             frame.methodName == "formatMeasureShort")
        }
        if (!hasFormatterFrame) {
            return false
        }

        // 3. Must be running under Looper / Handler message dispatch or Activity lifecycle
        val hasLooperOrLifecycle = mainStackTrace.any { frame ->
            (frame.className == "android.os.Looper" && (frame.methodName == "loopOnce" || frame.methodName == "loop")) ||
            (frame.className == "android.os.Handler" && (frame.methodName == "dispatchMessage" || frame.methodName == "handleCallback")) ||
            (frame.className == "android.app.ActivityThread" && frame.methodName == "main") ||
            frame.className.startsWith("androidx.recyclerview.widget.")
        }
        if (!hasLooperOrLifecycle) {
            return false
        }

        // 4. Must NOT contain any application business logic (UI Activity / Fragment / Dialog / Adapter / ViewHolder allowed)
        val noAppBusinessLogic = mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } ||
            mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.all { frame ->
                frame.className.endsWith("Activity") || frame.className.contains("Activity$") ||
                frame.className.endsWith("Fragment") || frame.className.contains("Fragment$") ||
                frame.className.endsWith("Dialog") || frame.className.contains("Dialog$") ||
                frame.className.endsWith("DialogFragment") || frame.className.contains("DialogFragment$") ||
                frame.className.endsWith("Adapter") || frame.className.contains("Adapter$") ||
                frame.className.endsWith("ViewHolder") || frame.className.contains("ViewHolder$") ||
                frame.className.endsWith("View") || frame.className.contains("View$") ||
                frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
            }
        if (!noAppBusinessLogic) {
            return false
        }

        // 5. Must NOT contain any framework blocking primitives
        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noOtherBlockingPrimitives
    }

    /**
     * Filter 87: Main thread is sampled during layout inflation while initializing
     * a TextInputLayout or its internal delegates (e.g. EndCompoundLayout, StartCompoundLayout,
     * IndicatorViewController, CollapsingTextHelper, MaterialShapeDrawable, etc.),
     * thread state RUNNABLE (reported from an SDMC G1 Android TV box, SDK 34, app 2.2.1-GOOGLE).
     *
     * During layout inflation under Activity `onCreate` (or window setup), `TextInputLayout`
     * resolves complex style attributes, computes shape appearances, and constructs its helper
     * delegate components. On low-end CPU-constrained Android TV devices, concurrent background
     * worker threads (Firebase, SSDP/DLNA discovery, HTTP server listeners) cause CPU contention
     * that momentarily stretches layout inflation duration beyond the watchdog threshold while
     * the main thread is simply executing in-memory `TextInputLayout` view initialization.
     *
     * In release builds, `TextInputLayout` helper classes and caller callbacks are minified by R8
     * to short names (e.g. `bz1`, `as`, `dg1`) that lack platform package prefixes, so
     * `isPureFrameworkStack` evaluates to false, and Filter 10 (`isColdStartLayoutInflateStall`)
     * requires `topFrame.methodName == "<init>"`. Filter 87 (`isTextInputLayoutInflateStall`)
     * detects when the main thread is executing in-memory `TextInputLayout` construction
     * during layout inflation under an Activity lifecycle or window creation callback,
     * with zero application business logic and no framework blocking primitives held.
     */
    fun isTextInputLayoutInflateStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        // 1. Must contain a TextInputLayout frame
        val hasTextInputLayout = mainStackTrace.any { frame ->
            frame.className == "com.google.android.material.textfield.TextInputLayout" ||
            frame.className.startsWith("com.google.android.material.textfield.")
        }
        if (!hasTextInputLayout) {
            return false
        }

        // 2. Top frame must be in TextInputLayout, related Material/framework UI classes,
        // or an R8-obfuscated non-platform library class invoked during TextInputLayout construction
        val isTopFrameValid =
            topFrame.className == "com.google.android.material.textfield.TextInputLayout" ||
            topFrame.className.startsWith("com.google.android.material.textfield.") ||
            topFrame.className.startsWith("com.google.android.material.shape.") ||
            topFrame.className.startsWith("com.google.android.material.internal.") ||
            topFrame.className.startsWith("com.google.android.material.resources.") ||
            topFrame.className.startsWith("com.google.android.material.color.") ||
            topFrame.className.startsWith("com.google.android.material.animation.") ||
            topFrame.className.startsWith("android.widget.") ||
            topFrame.className.startsWith("android.view.") ||
            topFrame.className.startsWith("android.graphics.") ||
            topFrame.className.startsWith("android.content.res.") ||
            topFrame.className.startsWith("android.text.") ||
            topFrame.className.startsWith("java.lang.reflect.") ||
            (PLATFORM_PREFIXES.none { topFrame.className.startsWith(it) } &&
             !topFrame.className.startsWith(APP_PACKAGE))

        if (!isTopFrameValid) {
            return false
        }

        // 3. Must be in layout inflation (LayoutInflater or View.inflate)
        val hasLayoutInflater = mainStackTrace.any {
            (it.className == "android.view.LayoutInflater" &&
             (it.methodName == "inflate" || it.methodName == "rInflate" ||
              it.methodName == "rInflateChildren" || it.methodName == "createViewFromTag" ||
              it.methodName == "createView" || it.methodName == "onCreateView")) ||
            (it.className == "android.view.View" && it.methodName == "inflate")
        }
        if (!hasLayoutInflater) {
            return false
        }

        // 4. Must be under Activity / lifecycle launch / window creation
        val hasActivityOrWindowLifecycle = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" &&
             (it.methodName == "performLaunchActivity" || it.methodName == "handleLaunchActivity" ||
              it.methodName == "main" || it.methodName == "handleResumeActivity" ||
              it.methodName == "handleRelaunchActivity")) ||
            (it.className == "android.app.Activity" &&
             (it.methodName == "performCreate" || it.methodName == "setContentView")) ||
            (it.className == "android.app.Instrumentation" &&
             it.methodName == "callActivityOnCreate") ||
            (it.className.endsWith("Activity") &&
             (it.methodName == "onCreate" || it.methodName == "setContentView")) ||
            (it.className.endsWith("Dialog") &&
             (it.methodName == "show" || it.methodName == "onCreate" || it.methodName == "setContentView"))
        }
        if (!hasActivityOrWindowLifecycle) {
            return false
        }

        // 5. Must NOT contain any application business logic (only Activity / Fragment / Dialog / ViewHolder frames allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.endsWith("Activity") &&
            !frame.className.contains("Activity$") &&
            !frame.className.endsWith("Fragment") &&
            !frame.className.contains("Fragment$") &&
            !frame.className.endsWith("Dialog") &&
            !frame.className.contains("Dialog$") &&
            !frame.className.endsWith("DialogFragment") &&
            !frame.className.contains("DialogFragment$") &&
            !frame.className.endsWith("ViewHolder") &&
            !frame.className.contains("ViewHolder$") &&
            !frame.className.endsWith("View") &&
            !frame.className.contains("View$") &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!noAppBusinessLogic) {
            return false
        }

        // 6. Must NOT contain any blocking primitives
        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noOtherBlockingPrimitives
    }

    /**
     * Identifies a main-thread stack where the top frame is sampled inside HONOR / Huawei
     * vendor framework factory or trace methods (`HwFrameworkFactoryImpl.getHiTraceHandler`,
     * `HwFrameworkFactory.getHiTraceHandler`, `HnFrameworkFactoryImpl`, or HiTrace trace handlers)
     * during main looper message loop dispatch (`Looper.loopOnce`, `Looper.loop`, or `Handler.dispatchMessage`).
     *
     * On Honor and Huawei devices running Magic UI / EMUI ROMs, the Android framework's
     * `android.os.Looper.loopOnce` (and `Looper.loop`) is instrumented by the vendor ROM to invoke
     * `HwFrameworkFactory.getHiTraceHandler()` on each iteration for performance and latency tracing.
     * In this state, the main thread is RUNNABLE, executing sub-microsecond in-memory vendor framework
     * handler lookup. No application code is running (zero `za.kilowatch.ultimatefilemanager` frames)
     * and no framework blocking primitives (locks, disk/network I/O, database, Binder IPC) are held.
     */
    fun isHonorHuaweiHiTraceLooperStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        val isTopFrameVendorFactoryOrTrace =
            topFrame.className.startsWith("hihonor.android.common.HwFrameworkFactory") ||
            topFrame.className.startsWith("huawei.android.common.HwFrameworkFactory") ||
            topFrame.className.startsWith("com.hihonor.common.HnFrameworkFactory") ||
            topFrame.className.startsWith("com.huawei.android.common.") ||
            topFrame.className.startsWith("android.common.HwFrameworkFactory") ||
            topFrame.className.contains("HwFrameworkFactory") ||
            topFrame.className.contains("HiTrace") ||
            topFrame.methodName == "getHiTraceHandler" ||
            (topFrame.className.startsWith("android.os.Trace") &&
             (topFrame.methodName == "traceBegin" || topFrame.methodName == "traceEnd" ||
              topFrame.methodName == "asyncTraceBegin" || topFrame.methodName == "asyncTraceEnd"))

        if (!isTopFrameVendorFactoryOrTrace) {
            return false
        }

        val hasVendorFactoryOrTraceFrame = mainStackTrace.any { frame ->
            frame.className.contains("HwFrameworkFactory") ||
            frame.className.contains("HnFrameworkFactory") ||
            frame.className.contains("HiTrace") ||
            frame.className.startsWith("hihonor.") ||
            frame.className.startsWith("com.hihonor.") ||
            frame.className.startsWith("huawei.") ||
            frame.className.startsWith("com.huawei.")
        }
        if (!hasVendorFactoryOrTraceFrame) {
            return false
        }

        val hasLooperTraversal = mainStackTrace.any { frame ->
            (frame.className == "android.os.Looper" &&
             (frame.methodName == "loopOnce" || frame.methodName == "loop")) ||
            (frame.className == "android.os.Handler" && frame.methodName == "dispatchMessage") ||
            frame.className == "android.app.ActivityThread"
        }
        if (!hasLooperTraversal) {
            return false
        }

        val noAppBusinessLogic = mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }
        if (!noAppBusinessLogic) {
            return false
        }

        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noOtherBlockingPrimitives
    }

    /**
     * Identifies a main-thread stack where the main thread is sampled during Activity destruction,
     * window removal, or view hierarchy detachment (`ActivityThread.handleDestroyActivity` /
     * `performDestroyActivity` -> `DestroyActivityItem.execute` -> `WindowManagerGlobal.removeViewImmediate` /
     * `removeViewLocked` -> `ViewRootImpl.die` / `doDie` -> `ViewRootImpl.dispatchDetachedFromWindow` ->
     * `ViewGroup.dispatchDetachedFromWindow` -> `View.cleanupDraw` / `onDetachedFromWindowInternal` /
     * `cancelInvalidate` -> `Handler.removeMessages` / `MessageQueue.removeMessagesLegacy`),
     * thread state RUNNABLE (reported from a Samsung SM-A346E, Android 16 / SDK 36, app 2.2.6-GOOGLE).
     *
     * During Activity teardown or window dismissal, the Android framework dispatches window removal and
     * view detachment recursively through the view tree, cleaning up draw state and canceling pending
     * invalidation messages in the Handler/MessageQueue. This is pure in-memory framework view teardown
     * taking microseconds with no loops, locks, file/network I/O, database access, or IPC.
     *
     * Because `CrashReportManager`'s `ActivityThread.mH` hook callback (`installActivityThreadCrashHook`)
     * sits on `ActivityThread$H.handleMessage`, the stack trace contains `za.kilowatch.ultimatefilemanager`
     * frames, causing `isPureFrameworkStack` to evaluate to false.
     *
     * With zero application business logic and no framework blocking primitives held, this is a false
     * positive caused by background thread CPU contention delaying the watchdog heartbeat. Genuine freezes
     * keeping the main thread parked inside application business logic or blocking primitives continue
     * to be reported.
     */
    fun isActivityDestroyViewDetachStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        val hasActivityThreadMainOrLooper = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" && it.methodName == "main") ||
            (it.className == "android.os.Looper" && (it.methodName == "loopOnce" || it.methodName == "loop"))
        }
        if (!hasActivityThreadMainOrLooper) {
            return false
        }

        // Must be in an Activity destroy lifecycle path or WindowManager view removal path
        val hasDestroyOrDetachLifecycle = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" &&
             (it.methodName == "handleDestroyActivity" ||
              it.methodName == "performDestroyActivity" ||
              it.methodName == "cleanUpPendingRemoveWindows")) ||
            it.className == "android.app.servertransaction.DestroyActivityItem" ||
            (it.className.startsWith("android.view.WindowManagerGlobal") &&
             (it.methodName == "removeViewImmediate" || it.methodName == "removeView" ||
              it.methodName == "removeViewLocked" || it.methodName == "doRemoveView")) ||
            (it.className.startsWith("android.view.WindowManagerImpl") &&
             (it.methodName == "removeViewImmediate" || it.methodName == "removeView")) ||
            (it.className == "android.view.ViewRootImpl" &&
             (it.methodName == "die" || it.methodName == "doDie" || it.methodName == "dispatchDetachedFromWindow"))
        }
        if (!hasDestroyOrDetachLifecycle) {
            return false
        }

        // Must involve view hierarchy detachment, draw cleanup, message queue cleanup, or hardware renderer destruction
        val hasViewDetachOrDrawCleanup = mainStackTrace.any {
            (it.className == "android.view.ViewRootImpl" &&
             (it.methodName == "dispatchDetachedFromWindow" || it.methodName == "doDie" ||
              it.methodName == "die" || it.methodName == "cancelInvalidate" ||
              it.methodName == "destroyHardwareRenderer")) ||
            (it.className == "android.view.ViewGroup" &&
             (it.methodName == "dispatchDetachedFromWindow" || it.methodName == "dispatchDetachedFromWindowInternal")) ||
            (it.className == "android.view.View" &&
             (it.methodName == "dispatchDetachedFromWindow" || it.methodName == "onDetachedFromWindowInternal" ||
              it.methodName == "onDetachedFromWindow" || it.methodName == "cleanupDraw")) ||
            (it.className == "android.os.Handler" &&
             (it.methodName == "removeMessages" || it.methodName == "removeCallbacksAndMessages")) ||
            (it.className == "android.os.MessageQueue" &&
             (it.methodName == "removeMessages" || it.methodName == "removeMessagesLegacy" || it.methodName == "removeCallbacksAndMessages"))
        }
        if (!hasViewDetachOrDrawCleanup) {
            return false
        }

        // Must NOT contain any application business logic (CrashReportManager hook frames allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!noAppBusinessLogic) {
            return false
        }

        // Must NOT contain any blocking primitives
        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        if (!noOtherBlockingPrimitives) {
            return false
        }

        val validStackFrames = mainStackTrace.all { frame ->
            PLATFORM_PREFIXES.any { frame.className.startsWith(it) } ||
            frame.className.startsWith("androidx.") ||
            frame.className.startsWith("kotlin.") ||
            frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager") ||
            (PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
             !frame.className.startsWith(APP_PACKAGE))
        }
        return validStackFrames
    }

    internal fun isActivityThreadCrashHookFrame(
        frame: StackTraceElement,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (frame.methodName != "handleMessage") return false
        val idx = mainStackTrace.indexOf(frame)
        if (idx == -1) return false
        val nextFrame = mainStackTrace.getOrNull(idx + 1)
        if (nextFrame?.className != "android.os.Handler" || nextFrame.methodName != "dispatchMessage") {
            return false
        }
        val prevFrame = mainStackTrace.getOrNull(idx - 1)
        return prevFrame?.className?.startsWith("android.app.ActivityThread") == true
    }

    /**
     * Identifies a main-thread stack sampled inside Android framework `QueuedWork.waitToFinish()`
     * or `QueuedWork.processPendingWork()` during Activity or Service lifecycle teardown (e.g.
     * `ActivityThread.handleStopActivity` / `performStopActivityInner` / `handlePauseActivity` /
     * `performPauseActivity` / `handleSleeping` / `handleStopService` / `handleServiceArgs` /
     * `handleReceiver` or `servertransaction.StopActivityItem` -> `QueuedWork.waitToFinish` ->
     * `QueuedWork.processPendingWork`), thread state BLOCKED or RUNNABLE (reported from a Hisense
     * SmartTV 4K, Android 11 / SDK 31, app 2.2.4-GOOGLE).
     *
     * During Activity teardown or lifecycle transitions, framework `ActivityThread.handleStopActivity`
     * unconditionally invokes `QueuedWork.waitToFinish()` on the main thread to ensure any pending
     * asynchronous `SharedPreferences` writes scheduled across the entire application process (by
     * libraries, SDKs, or background workers) have finished writing and flushing to disk. On slow or
     * flash-constrained Android TV storage under concurrent disk I/O, background writes executed by
     * `queued-work-looper` hold `QueuedWork.sProcessingWork`, causing the main thread to block at
     * `QueuedWork.processPendingWork(QueuedWork.java:252)` on `synchronized (sProcessingWork)` for >5 s.
     *
     * Because `CrashReportManager`'s `ActivityThread.mH` hook callback (`installActivityThreadCrashHook`)
     * sits on `ActivityThread$H.handleMessage` and is obfuscated by R8 to short names (e.g. `ww1.handleMessage`),
     * `isPureFrameworkStack` previously evaluated to false.
     *
     * With zero application business logic executing and no framework blocking primitives held outside
     * `QueuedWork`, this is a pure Android framework asynchronous persistence barrier where the app
     * is not frozen in application code. Genuine freezes keeping the main thread parked inside
     * application business logic or custom blocking primitives continue to be reported.
     */
    fun isQueuedWorkWaitToFinishStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        val hasActivityThreadMainOrLooper = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" && it.methodName == "main") ||
            (it.className == "android.os.Looper" && (it.methodName == "loopOnce" || it.methodName == "loop"))
        }
        if (!hasActivityThreadMainOrLooper) {
            return false
        }

        // Must involve QueuedWork waitToFinish or processPendingWork
        val hasQueuedWorkWaitToFinish = mainStackTrace.any {
            it.className == "android.app.QueuedWork" &&
            (it.methodName == "waitToFinish" || it.methodName == "processPendingWork")
        }
        if (!hasQueuedWorkWaitToFinish) {
            return false
        }

        // Must be in an ActivityThread or ServerTransaction lifecycle path where QueuedWork.waitToFinish is called
        val hasLifecycleContext = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" &&
             (it.methodName == "handleStopActivity" ||
              it.methodName == "performStopActivityInner" ||
              it.methodName == "handlePauseActivity" ||
              it.methodName == "performPauseActivity" ||
              it.methodName == "handleSleeping" ||
              it.methodName == "handleStopService" ||
              it.methodName == "handleServiceArgs" ||
              it.methodName == "handleReceiver")) ||
            it.className.startsWith("android.app.servertransaction.")
        }
        if (!hasLifecycleContext) {
            return false
        }

        // Must NOT contain any application business logic (CrashReportManager hook frames allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!noAppBusinessLogic) {
            return false
        }

        // Must NOT contain any external blocking primitives (Binder IPC, custom network sockets, DB)
        val noExternalBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.sqlite")
        }
        if (!noExternalBlockingPrimitives) {
            return false
        }

        // All frames must be platform, AndroidX, Kotlin, CrashReportManager, or R8-obfuscated non-app classes
        val validStackFrames = mainStackTrace.all { frame ->
            PLATFORM_PREFIXES.any { frame.className.startsWith(it) } ||
            frame.className.startsWith("androidx.") ||
            frame.className.startsWith("kotlin.") ||
            frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager") ||
            (PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
             !frame.className.startsWith(APP_PACKAGE))
        }
        return validStackFrames
    }

    /**
     * Filter 91: Identifies a main-thread stack sampled inside an Activity constructor or its
     * AndroidX/framework super-constructor initialization chain during reflection-based activity
     * instantiation (e.g. `ActivityThread.performLaunchActivity` -> `Instrumentation.newActivity` ->
     * `AppComponentFactory.instantiateActivity` -> `Class.newInstance` -> `SafPickerActivity.<init>` ->
     * `AppCompatActivity.<init>` -> `FragmentActivity.<init>` -> `ComponentActivity.<init>`), thread state
     * RUNNABLE (reported on skyworth SWTV-22AE, Android 11 / SDK 30, app 2.2.4-GOOGLE).
     *
     * During Activity launch, the Android framework instantiates the Activity class via reflection
     * (`Class.newInstance`). In Dalvik/ART bytecode, the Activity's `<init>` constructor invokes `super.<init>()`
     * up the hierarchy before any subclass constructor body or field initializers execute. In AndroidX,
     * `ComponentActivity.<init>` initializes in-memory architecture components (SavedStateRegistry,
     * LifecycleRegistry, ContextAwareHelper, ActivityResultRegistry).
     *
     * On low-end Android TV hardware under heavy background CPU contention (e.g. concurrent SSH server,
     * DLNA/SSDP discovery, NanoHTTPD listeners, Firebase background threads, and JIT compilation),
     * the watchdog timer can expire while the main thread is executing this in-memory constructor chain.
     * Because the stack contains the Activity's `<init>` and R8-obfuscated AndroidX superclasses,
     * `isPureFrameworkStack` evaluates to false, and Filter 26 (`isActivityConstructorLifecycleStall`)
     * only matched when `topFrame?.methodName == "getLifecycle"`.
     *
     * With zero application business logic executing and no framework blocking primitives held,
     * this is a pure framework/AndroidX in-memory activity instantiation stall where the app is
     * not frozen in application code. Genuine freezes keeping the main thread parked inside
     * application business logic, custom constructor helpers, or blocking primitives continue to be reported.
     */
    fun isActivityConstructorInstantiationStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        val hasActivityThreadMainOrLooper = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" && it.methodName == "main") ||
            (it.className == "android.os.Looper" && (it.methodName == "loopOnce" || it.methodName == "loop"))
        }
        if (!hasActivityThreadMainOrLooper) {
            return false
        }

        val hasActivityLaunchLifecycle = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" &&
             (it.methodName == "performLaunchActivity" ||
              it.methodName == "handleLaunchActivity")) ||
            (it.className == "android.app.Instrumentation" && it.methodName == "newActivity") ||
            (it.className == "android.app.AppComponentFactory" && it.methodName == "instantiateActivity") ||
            it.className.startsWith("android.app.servertransaction.LaunchActivityItem") ||
            it.className.startsWith("android.app.servertransaction.")
        }
        if (!hasActivityLaunchLifecycle) {
            return false
        }

        val newInstanceIdx = mainStackTrace.indexOfFirst {
            (it.className == "java.lang.Class" && (it.methodName == "newInstance" || it.methodName == "newInstance0")) ||
            (it.className == "java.lang.reflect.Constructor" && it.methodName == "newInstance")
        }
        if (newInstanceIdx <= 0) {
            return false
        }

        val hasActivityConstructor = mainStackTrace.any {
            it.methodName == "<init>" && it.className.endsWith("Activity")
        }
        if (!hasActivityConstructor) {
            return false
        }

        // Must NOT contain any application business logic (CrashReportManager hook frames and Activity <init> allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager") &&
            !isActivityThreadCrashHookFrame(frame, mainStackTrace) &&
            !(frame.methodName == "<init>" && frame.className.endsWith("Activity"))
        }
        if (!noAppBusinessLogic) {
            return false
        }

        // Must NOT contain any external blocking primitives
        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        if (!noOtherBlockingPrimitives) {
            return false
        }

        // All frames above newInstance must be platform, AndroidX, Kotlin, CrashReportManager, or non-app classes
        val validStackFrames = mainStackTrace.slice(0 until newInstanceIdx).all { frame ->
            PLATFORM_PREFIXES.any { frame.className.startsWith(it) } ||
            frame.className.startsWith("androidx.") ||
            frame.className.startsWith("kotlin.") ||
            frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager") ||
            (frame.className.startsWith(APP_PACKAGE) && frame.methodName == "<init>" && frame.className.endsWith("Activity")) ||
            (PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
             !frame.className.startsWith(APP_PACKAGE))
        }
        return validStackFrames
    }

    /**
     * Filter 92: Identifies a main-thread stack sampled inside Android framework `Activity.onDestroy()`
     * while unregistering `OnBackInvokedCallback` via `WindowOnBackInvokedDispatcher` /
     * `ProxyOnBackInvokedDispatcher` (e.g. `ActivityThread.handleDestroyActivity` / `performDestroyActivity` ->
     * `Instrumentation.callActivityOnDestroy` -> `Activity.performDestroy` -> `Activity.onDestroy` ->
     * `ProxyOnBackInvokedDispatcher.unregisterOnBackInvokedCallback` ->
     * `WindowOnBackInvokedDispatcher.unregisterOnBackInvokedCallback` ->
     * `WindowOnBackInvokedDispatcher.removeCallbackInternal` -> `TreeMap.get` -> `TreeMap.getEntry`),
     * thread state RUNNABLE (reported on motorola moto g play - 2026, Android SDK 36, app 2.1.5-FOSS).
     *
     * In Android 13+ (API 33+) and modern Android 15/16 (SDK 35-36), Predictive Back Navigation registers
     * and unregisters back callbacks with `WindowOnBackInvokedDispatcher`. When an Activity is destroyed,
     * framework `Activity.onDestroy()` unregisters the activity's default back invoked callback from an
     * in-memory `TreeMap` / `PriorityQueue` inside `WindowOnBackInvokedDispatcher`.
     *
     * This is pure in-memory framework callback removal taking nanoseconds with no loops, locks, file/network
     * I/O, database access, or IPC. In release builds, the Activity class is obfuscated by R8 to short names
     * (e.g. `mm.onDestroy`, `mm.s`), and `CrashReportManager`'s `ActivityThread.mH` hook callback sits on
     * `ActivityThread$H.handleMessage` (obfuscated as `n31.handleMessage`), causing `isPureFrameworkStack`
     * to evaluate to false. Filter 89 (`isActivityDestroyViewDetachStall`) does not match because view hierarchy
     * detachment (`ViewRootImpl.die`) has already concluded or occurs separately from `Activity.onDestroy()`.
     *
     * On budget hardware under background CPU contention (concurrent DLNA SSDP listeners, NanoHTTPD servers,
     * and WorkManager background threads), the watchdog heartbeat can experience scheduling delays, sampling
     * the main thread during this in-memory teardown. With zero application business logic executing and no
     * framework blocking primitives held, this is a false positive. Genuine freezes keeping the main thread
     * parked inside application business logic or blocking primitives continue to be reported.
     */
    fun isActivityDestroyBackCallbackStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        val hasActivityThreadMainOrLooper = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" && it.methodName == "main") ||
            (it.className == "android.os.Looper" && (it.methodName == "loopOnce" || it.methodName == "loop"))
        }
        if (!hasActivityThreadMainOrLooper) {
            return false
        }

        // Must be in an Activity destroy lifecycle path
        val hasDestroyLifecycle = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" &&
             (it.methodName == "handleDestroyActivity" ||
              it.methodName == "performDestroyActivity" ||
              it.methodName == "cleanUpPendingRemoveWindows")) ||
            it.className.startsWith("android.app.servertransaction.DestroyActivityItem") ||
            (it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnDestroy") ||
            (it.className == "android.app.Activity" &&
             (it.methodName == "performDestroy" || it.methodName == "onDestroy"))
        }
        if (!hasDestroyLifecycle) {
            return false
        }

        // Must involve WindowOnBackInvokedDispatcher, ProxyOnBackInvokedDispatcher, or back callback removal
        val hasBackInvokedDispatcherFrame = mainStackTrace.any {
            it.className.contains("OnBackInvokedDispatcher") ||
            it.className.contains("OnBackPressedDispatcher") ||
            it.methodName == "unregisterOnBackInvokedCallback" ||
            it.methodName == "removeCallbackInternal"
        }
        if (!hasBackInvokedDispatcherFrame) {
            return false
        }

        // Top frame must be in a framework, collection, or dispatcher method
        val isTopFrameBackOrCollection =
            topFrame.className.startsWith("android.window.") ||
            topFrame.className.startsWith("java.util.") ||
            topFrame.className == "android.app.Activity" ||
            topFrame.className.startsWith("androidx.activity.")
        if (!isTopFrameBackOrCollection) {
            return false
        }

        // Must NOT contain any application business logic (CrashReportManager hook frames and Activity onDestroy allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager") &&
            !isActivityThreadCrashHookFrame(frame, mainStackTrace) &&
            !(frame.methodName == "onDestroy" && frame.className.endsWith("Activity"))
        }
        if (!noAppBusinessLogic) {
            return false
        }

        // Must NOT contain any blocking primitives (Binder IPC, locks, I/O, socket, DB)
        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        if (!noOtherBlockingPrimitives) {
            return false
        }

        // All frames must be platform, AndroidX, Kotlin, CrashReportManager, Activity lifecycle, or R8-obfuscated non-app classes
        val validStackFrames = mainStackTrace.all { frame ->
            PLATFORM_PREFIXES.any { frame.className.startsWith(it) } ||
            frame.className.startsWith("androidx.") ||
            frame.className.startsWith("kotlin.") ||
            frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager") ||
            (frame.className.startsWith(APP_PACKAGE) && frame.methodName == "onDestroy" && frame.className.endsWith("Activity")) ||
            (PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
             !frame.className.startsWith(APP_PACKAGE))
        }
        return validStackFrames
    }

    /**
     * Filter 93: Main thread is sampled during layout inflation while constructing a
     * `MaterialCheckBox` (e.g. `MaterialCheckBox.a`, `MaterialCheckBox.<init>`,
     * `Constructor.newInstance0`, `LayoutInflater.createView`/`rInflate`/`inflate`)
     * under an Activity or Dialog creation lifecycle callback, thread state RUNNABLE
     * (reported on Google rk3326_sgo, Android SDK 32, app 2.2.6-GOOGLE).
     *
     * During view inflation, `MaterialCheckBox.<init>` resolves Material theme attributes,
     * button tint lists, and animated checkbox drawables in memory. On low-end devices under
     * heavy background CPU/disk contention (e.g. concurrent filesystem traversal and archive
     * extraction workers), the watchdog timer can sample the main thread inside this in-memory
     * Material widget constructor. Zero application business logic is running outside standard
     * Activity/Fragment/Dialog lifecycle callbacks and no blocking primitives are held.
     */
    fun isMaterialCheckBoxLayoutInflateStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        // 1. Top frame must be in MaterialCheckBox or related CheckBox/Material styling classes
        val isTopFrameMaterialCheckBox =
            topFrame.className == "com.google.android.material.checkbox.MaterialCheckBox" ||
            topFrame.className.startsWith("com.google.android.material.checkbox.") ||
            topFrame.className == "androidx.appcompat.widget.AppCompatCheckBox" ||
            topFrame.className == "android.widget.CheckBox" ||
            topFrame.className == "android.widget.CompoundButton" ||
            topFrame.className.startsWith("com.google.android.material.shape.") ||
            topFrame.className.startsWith("com.google.android.material.color.") ||
            topFrame.className.startsWith("com.google.android.material.resources.")
        if (!isTopFrameMaterialCheckBox) {
            return false
        }

        // 2. Must contain a MaterialCheckBox frame
        val hasMaterialCheckBox = mainStackTrace.any {
            it.className == "com.google.android.material.checkbox.MaterialCheckBox" ||
            it.className.startsWith("com.google.android.material.checkbox.")
        }
        if (!hasMaterialCheckBox) {
            return false
        }

        // 3. Must be in layout inflation (LayoutInflater or View.inflate)
        val hasLayoutInflater = mainStackTrace.any {
            (it.className == "android.view.LayoutInflater" &&
             (it.methodName == "inflate" || it.methodName == "rInflate" ||
              it.methodName == "rInflateChildren" || it.methodName == "createViewFromTag" ||
              it.methodName == "createView" || it.methodName == "onCreateView")) ||
            (it.className == "android.view.View" && it.methodName == "inflate")
        }
        if (!hasLayoutInflater) {
            return false
        }

        // 4. Must be under Activity / lifecycle launch / window creation
        val hasActivityOrWindowLifecycle = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" &&
             (it.methodName == "performLaunchActivity" || it.methodName == "handleLaunchActivity" ||
              it.methodName == "main" || it.methodName == "handleResumeActivity" ||
              it.methodName == "handleRelaunchActivity")) ||
            (it.className == "android.app.Activity" &&
             (it.methodName == "performCreate" || it.methodName == "setContentView")) ||
            (it.className == "android.app.Instrumentation" &&
             it.methodName == "callActivityOnCreate") ||
            (it.className.endsWith("Activity") &&
             (it.methodName == "onCreate" || it.methodName == "setContentView")) ||
            (it.className.endsWith("Dialog") &&
             (it.methodName == "show" || it.methodName == "onCreate" || it.methodName == "setContentView"))
        }
        if (!hasActivityOrWindowLifecycle) {
            return false
        }

        // 5. Must NOT contain any application business logic (only Activity / Fragment / Dialog / ViewHolder / View frames allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.endsWith("Activity") &&
            !frame.className.contains("Activity$") &&
            !frame.className.endsWith("Fragment") &&
            !frame.className.contains("Fragment$") &&
            !frame.className.endsWith("Dialog") &&
            !frame.className.contains("Dialog$") &&
            !frame.className.endsWith("DialogFragment") &&
            !frame.className.contains("DialogFragment$") &&
            !frame.className.endsWith("ViewHolder") &&
            !frame.className.contains("ViewHolder$") &&
            !frame.className.endsWith("View") &&
            !frame.className.contains("View$") &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!noAppBusinessLogic) {
            return false
        }

        // 6. Must NOT contain any blocking primitives
        val noOtherBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noOtherBlockingPrimitives
    }

    /**
     * Filter 94: Main thread is sampled inside `android.text.StaticLayout` layout generation
     * (`StaticLayout.generate`, `StaticLayout.out`, `StaticLayout.<init>`,
     * `StaticLayout.calculateEllipsis`, or `StaticLayout$Builder.build`) while a main-looper
     * Runnable updates a `TextView` via `TextView.setText` -> `checkForRelayout` ->
     * `makeNewLayout` -> `makeSingleLayout`, thread state RUNNABLE (reported on Haier
     * Haier MatrixTV DE, Android 14 / SDK 34, app 2.2.6-GOOGLE).
     *
     * This is the `StaticLayout.generate`-top counterpart to Filter 65
     * (`isTextViewSetTextLineBreakerStall`), which sampled one frame deeper inside
     * `LineBreaker$Result.getLineCount` / `LineBreaker.computeLineBreaks` on the identical
     * `TextView.setText` -> `checkForRelayout` -> `makeNewLayout` -> `makeSingleLayout` ->
     * `StaticLayout$Builder.build` -> `StaticLayout.<init>` -> `StaticLayout.generate` chain
     * dispatched from a main-looper Runnable (`run()` sitting directly on
     * `Handler.handleCallback`). Standard in-memory `StaticLayout` text relayout on a UI
     * TextView cannot by itself hold the main thread for >5 s; the stall is CPU contention /
     * background worker starvation on low-end Android TV hardware (concurrent DLNA/SSDP,
     * NanoHttpd, FileServer, and coroutine workers) or a post-stall backlog sample.
     * Genuine freezes with app business logic frames (`APP_PACKAGE`) or any blocking
     * primitive (lock, file/network/database I/O, or binder transaction) continue to be
     * reported.
     */
    fun isTextViewSetTextStaticLayoutStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        // 1. Top frame must be inside StaticLayout / StaticLayout$Builder layout generation
        val isTopFrameStaticLayout =
            (topFrame.className == "android.text.StaticLayout" &&
             (topFrame.methodName == "generate" ||
              topFrame.methodName == "out" ||
              topFrame.methodName == "<init>" ||
              topFrame.methodName == "calculateEllipsis")) ||
            (topFrame.className == "android.text.StaticLayout\$Builder" &&
             topFrame.methodName == "build")
        if (!isTopFrameStaticLayout) {
            return false
        }

        // 2. Must be reached from TextView.makeSingleLayout / makeNewLayout and checkForRelayout
        val hasTextViewLayout = mainStackTrace.any {
            it.className == "android.widget.TextView" &&
            (it.methodName == "makeNewLayout" || it.methodName == "makeSingleLayout")
        } && mainStackTrace.any {
            it.className == "android.widget.TextView" && it.methodName == "checkForRelayout"
        }
        if (!hasTextViewLayout) {
            return false
        }

        // 3. Must be triggered by TextView.setText
        val hasTextViewSetText = mainStackTrace.any {
            it.className == "android.widget.TextView" && it.methodName == "setText"
        }
        if (!hasTextViewSetText) {
            return false
        }

        // 4. Must be dispatched from a main-looper Runnable directly above Handler.handleCallback
        val hasHandlerCallbackRunnable = mainStackTrace.withIndex().any { (i, frame) ->
            frame.methodName == "run" &&
            PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
            mainStackTrace.getOrNull(i + 1)?.let { next ->
                next.className == "android.os.Handler" && next.methodName == "handleCallback"
            } == true
        }
        if (!hasHandlerCallbackRunnable) {
            return false
        }

        // 5. Must NOT contain un-obfuscated app package business logic frames
        if (mainStackTrace.any { it.className.startsWith(APP_PACKAGE) }) {
            return false
        }

        // 6. Must NOT contain any blocking primitives
        val noBlockingPrimitives = mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
        return noBlockingPrimitives
    }

    /**
     * Filter 95: Main thread is sampled inside single-line `BoringLayout` / `TextLine` /
     * `Paint.nGetRunCharacterAdvance` glyph-advance measurement while a main-looper Runnable
     * updates a `TextView` via `TextView.setText` -> `checkForRelayout` -> `makeNewLayout` ->
     * `makeSingleLayout` -> `BoringLayout.isBoring` -> `TextLine.metrics` -> `TextLine.measure` ->
     * `TextLine.measureRun` -> `TextLine.handleRun` -> `TextLine.handleText` ->
     * `TextLine.getRunAdvance` -> `Paint.getRunCharacterAdvance` -> `Paint.nGetRunCharacterAdvance`
     * (reported on Haier Haier MatrixTV DE, Android 14 / SDK 34, app 2.2.6-GOOGLE).
     *
     * This is the single-line `BoringLayout` / `TextLine` / `Paint` counterpart to Filter 65
     * (`isTextViewSetTextLineBreakerStall`) and Filter 94 (`isTextViewSetTextStaticLayoutStall`),
     * triggered when `TextView.makeSingleLayout` evaluates `BoringLayout.isBoring` during an
     * in-memory `TextView.setText` relayout dispatched by a main-looper Runnable (`run()` sitting
     * directly on `Handler.handleCallback`). Standard in-memory `Paint.nGetRunCharacterAdvance` /
     * `BoringLayout.isBoring` glyph measurement on a UI `TextView` cannot by itself hold the main
     * thread for >5 s; the stall is CPU contention / background worker starvation on low-end
     * Android TV hardware (concurrent network transfer, DLNA/SSDP, NanoHttpd, and coroutine
     * workers) or a post-stall backlog sample. Genuine freezes with app business logic frames
     * (`APP_PACKAGE`) or any blocking primitive (lock, file/network/database I/O, or binder
     * transaction) continue to be reported.
     */
    fun isTextViewSetTextBoringLayoutStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        // 1. Top frame must be inside Paint glyph advance/metrics, TextLine measurement, or BoringLayout
        val isTopFrameBoringMeasure =
            (topFrame.className == "android.graphics.Paint" &&
             (topFrame.methodName == "nGetRunCharacterAdvance" ||
              topFrame.methodName == "getRunCharacterAdvance" ||
              topFrame.methodName == "nGetRunAdvance" ||
              topFrame.methodName == "getRunAdvance" ||
              topFrame.methodName == "nGetFontMetricsInt" ||
              topFrame.methodName == "getFontMetricsInt")) ||
            (topFrame.className == "android.text.TextLine" &&
             (topFrame.methodName == "getRunAdvance" ||
              topFrame.methodName == "handleText" ||
              topFrame.methodName == "handleRun" ||
              topFrame.methodName == "measureRun" ||
              topFrame.methodName == "measure" ||
              topFrame.methodName == "metrics" ||
              topFrame.methodName == "expandMetricsFromPaint")) ||
            (topFrame.className == "android.text.BoringLayout" &&
             (topFrame.methodName == "isBoring" ||
              topFrame.methodName == "init" ||
              topFrame.methodName == "make" ||
              topFrame.methodName == "replaceOrMake"))
        if (!isTopFrameBoringMeasure) {
            return false
        }

        // 2. Must pass through BoringLayout and TextView layout relayout frames
        val hasBoringLayout = mainStackTrace.any {
            it.className == "android.text.BoringLayout" &&
            (it.methodName == "isBoring" || it.methodName == "init" ||
             it.methodName == "make" || it.methodName == "replaceOrMake")
        }
        val hasTextViewLayout = mainStackTrace.any {
            it.className == "android.widget.TextView" &&
            (it.methodName == "makeNewLayout" || it.methodName == "makeSingleLayout")
        } && mainStackTrace.any {
            it.className == "android.widget.TextView" && it.methodName == "checkForRelayout"
        }
        if (!hasBoringLayout || !hasTextViewLayout) {
            return false
        }

        // 3. Must be triggered by TextView.setText
        val hasTextViewSetText = mainStackTrace.any {
            it.className == "android.widget.TextView" && it.methodName == "setText"
        }
        if (!hasTextViewSetText) {
            return false
        }

        // 4. Must be dispatched from a main-looper Runnable directly above Handler.handleCallback
        val hasHandlerCallbackRunnable = mainStackTrace.withIndex().any { (i, frame) ->
            frame.methodName == "run" &&
            PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
            mainStackTrace.getOrNull(i + 1)?.let { next ->
                next.className == "android.os.Handler" && next.methodName == "handleCallback"
            } == true
        }
        if (!hasHandlerCallbackRunnable) {
            return false
        }

        // 5. Must NOT contain un-obfuscated app package business logic frames
        if (mainStackTrace.any { it.className.startsWith(APP_PACKAGE) }) {
            return false
        }

        // 6. Must NOT contain any blocking primitives
        return mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
    }

    /**
     * Filter 96: Main thread is sampled during Activity/Dialog layout inflation while
     * `android.widget.ProgressBar.<init>` initializes its accessibility state description via
     * `ProgressBar.setProgress` -> `formatStateDescription` -> `NumberFormat.getPercentInstance`
     * -> `LocaleData.get` -> `LocaleData.initLocaleData` -> `ICU.initLocaleDataNative`,
     * thread state RUNNABLE (reported on KONKA STREAM 2K Google TV, Android 11 / SDK 30,
     * app 2.2.8-GOOGLE).
     *
     * On Android 11+ (API 30+), `ProgressBar.<init>` unconditionally calls
     * `formatStateDescription()` when inflating `android:progress`, which triggers one-time
     * per-process ICU locale data loading (`ICU.initLocaleDataNative`). On low-end Android TV
     * hardware under cold-start CPU and flash contention (concurrent JIT, Profile Saver,
     * Firebase Measurement SQLite transactions, DLNA/SSDP, and NanoHttpd listeners), this
     * framework-internal locale load during `setContentView()` can exceed the 5 s watchdog
     * window with zero application business logic running and no blocking primitives held.
     */
    fun isProgressBarIcuLocaleInitInflateStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        // 1. Top frame must be inside ICU / LocaleData / NumberFormat / DecimalFormat / ProgressBar.formatStateDescription
        val isTopFrameIcuLocaleOrPercent =
            (topFrame.className == "libcore.icu.ICU" &&
             (topFrame.methodName == "initLocaleDataNative" ||
              topFrame.methodName == "getAvailableLocales" ||
              topFrame.methodName == "getBestDateTimePattern")) ||
            (topFrame.className == "libcore.icu.LocaleData" &&
             (topFrame.methodName == "initLocaleData" ||
              topFrame.methodName == "get" ||
              topFrame.methodName == "mapInvalidAndNullLocales")) ||
            (topFrame.className == "java.text.NumberFormat" &&
             (topFrame.methodName == "getInstance" ||
              topFrame.methodName == "getPercentInstance")) ||
            (topFrame.className == "java.text.DecimalFormat" &&
             topFrame.methodName == "<init>") ||
            (topFrame.className == "java.text.DecimalFormatSymbols" &&
             (topFrame.methodName == "getInstance" ||
              topFrame.methodName == "<init>" ||
              topFrame.methodName == "initialize")) ||
            (topFrame.className == "android.widget.ProgressBar" &&
             topFrame.methodName == "formatStateDescription")
        if (!isTopFrameIcuLocaleOrPercent) {
            return false
        }

        // 2. Must be inside ProgressBar.<init> formatting its progress state description
        val hasProgressBarInit = mainStackTrace.any {
            it.className == "android.widget.ProgressBar" && it.methodName == "<init>"
        }
        val hasProgressBarStateFormat = mainStackTrace.any {
            it.className == "android.widget.ProgressBar" &&
            (it.methodName == "formatStateDescription" ||
             it.methodName == "onProgressRefresh" ||
             it.methodName == "setProgressInternal" ||
             it.methodName == "setProgress")
        }
        if (!hasProgressBarInit || !hasProgressBarStateFormat) {
            return false
        }

        // 3. Must be inside LayoutInflater inflation
        val hasLayoutInflater = mainStackTrace.any {
            (it.className == "android.view.LayoutInflater" &&
             (it.methodName == "inflate" || it.methodName == "rInflate" ||
              it.methodName == "rInflateChildren" || it.methodName == "createViewFromTag" ||
              it.methodName == "createView" || it.methodName == "onCreateView")) ||
            (it.className == "android.view.View" && it.methodName == "inflate")
        }
        if (!hasLayoutInflater) {
            return false
        }

        // 4. Must be under Activity / lifecycle launch / window creation
        val hasActivityOrWindowLifecycle = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" &&
             (it.methodName == "performLaunchActivity" || it.methodName == "handleLaunchActivity" ||
              it.methodName == "main" || it.methodName == "handleResumeActivity" ||
              it.methodName == "handleRelaunchActivity")) ||
            (it.className == "android.app.Activity" &&
             (it.methodName == "performCreate" || it.methodName == "setContentView")) ||
            (it.className == "android.app.Instrumentation" &&
             it.methodName == "callActivityOnCreate") ||
            (it.className.endsWith("Activity") &&
             (it.methodName == "onCreate" || it.methodName == "setContentView")) ||
            (it.className.endsWith("Dialog") &&
             (it.methodName == "show" || it.methodName == "onCreate" || it.methodName == "setContentView"))
        }
        if (!hasActivityOrWindowLifecycle) {
            return false
        }

        // 5. Must NOT contain any application business logic (only Activity / Fragment / Dialog / ViewHolder / View frames allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.endsWith("Activity") &&
            !frame.className.contains("Activity$") &&
            !frame.className.endsWith("Fragment") &&
            !frame.className.contains("Fragment$") &&
            !frame.className.endsWith("Dialog") &&
            !frame.className.contains("Dialog$") &&
            !frame.className.endsWith("DialogFragment") &&
            !frame.className.contains("DialogFragment$") &&
            !frame.className.endsWith("ViewHolder") &&
            !frame.className.contains("ViewHolder$") &&
            !frame.className.endsWith("View") &&
            !frame.className.contains("View$") &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!noAppBusinessLogic) {
            return false
        }

        // 6. Must NOT contain any blocking primitives
        return mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
    }

    /**
     * Filter 97: Main thread is sampled reading a compiled layout XML from the APK via
     * `LayoutInflater.inflate` -> `Resources.getLayout` -> `Resources.loadXmlResourceParser` ->
     * `ResourcesImpl.loadXmlResourceParser` -> `AssetManager.openXmlBlockAsset` ->
     * `AssetManager.nativeOpenXmlAsset`, thread state RUNNABLE, inside a user click / D-pad
     * press handler (`View.performClick` / `onClick`) on an Activity/Fragment/Dialog before
     * `Dialog.show()` is invoked (reported on Sony BRAVIA 4K AE2, Android 14 / SDK 34,
     * app 2.2.8-GOOGLE).
     *
     * Counterpart to Filter 3 (`isDialogLayoutResourceStall`), which requires `Dialog.show()`
     * to already be on the stack. In UFM, custom dialog and popup layouts are inflated via
     * `layoutInflater.inflate(layoutRes, null)` immediately before calling
     * `MaterialAlertDialogBuilder.setView(...).show()`, so a cold-cache flash read on slow
     * Android TV eMMC storage (e.g. alongside background SMB thumbnail temp-file I/O) stalls
     * inside `AssetManager.nativeOpenXmlAsset` before `Dialog.show()` is reached, with zero
     * app business logic executing and no blocking primitives held.
     */
    fun isClickLayoutResourceLoadStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        // 1. Top frame must be inside AssetManager / Resources XML layout asset loading
        val isTopFrameXmlLayoutAssetLoad =
            (topFrame.className == "android.content.res.AssetManager" &&
             (topFrame.methodName == "nativeOpenXmlAsset" ||
              topFrame.methodName == "openXmlBlockAsset")) ||
            (topFrame.className == "android.content.res.ResourcesImpl" &&
             topFrame.methodName == "loadXmlResourceParser") ||
            (topFrame.className == "android.content.res.Resources" &&
             (topFrame.methodName == "loadXmlResourceParser" ||
              topFrame.methodName == "getLayout"))
        if (!isTopFrameXmlLayoutAssetLoad) {
            return false
        }

        // 2. Must be reading a layout XML via Resources.getLayout inside LayoutInflater.inflate
        val hasGetLayout = mainStackTrace.any {
            it.className == "android.content.res.Resources" && it.methodName == "getLayout"
        }
        val hasLayoutInflater = mainStackTrace.any {
            it.className == "android.view.LayoutInflater" &&
            (it.methodName == "inflate" || it.methodName == "parseInclude")
        }
        if (!hasGetLayout || !hasLayoutInflater) {
            return false
        }

        // 3. Must be triggered from a user click / D-pad press interaction (not RecyclerView scroll/bind)
        val hasClickDispatch = mainStackTrace.any {
            (it.className == "android.view.View" &&
             (it.methodName == "performClick" || it.methodName == "performClickInternal")) ||
            it.methodName == "onClick"
        }
        val hasRecyclerView = mainStackTrace.any {
            it.className.startsWith("androidx.recyclerview.")
        }
        if (!hasClickDispatch || hasRecyclerView) {
            return false
        }

        // 4. Must NOT contain any application business logic (only Activity / Fragment / Dialog / View frames allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.endsWith("Activity") &&
            !frame.className.contains("Activity$") &&
            !frame.className.endsWith("Fragment") &&
            !frame.className.contains("Fragment$") &&
            !frame.className.endsWith("Dialog") &&
            !frame.className.contains("Dialog$") &&
            !frame.className.endsWith("DialogFragment") &&
            !frame.className.contains("DialogFragment$") &&
            !frame.className.endsWith("View") &&
            !frame.className.contains("View$") &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!noAppBusinessLogic) {
            return false
        }

        // 5. Must NOT contain any blocking primitives
        return mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
    }

    /**
     * Filter 98: Main thread is sampled inside `AssetManager.nativeApplyStyle` /
     * `AssetManager.applyStyle` / `obtainStyledAttributes` while the Android framework
     * constructs the window's `DecorView` (`PhoneWindow.getDecorView` -> `installDecor` ->
     * `generateDecor` -> `DecorView.<init>` -> `FrameLayout.<init>` -> `ViewGroup.<init>` ->
     * `View.<init>`) during Activity cold-start `onCreate` (e.g. via `enableEdgeToEdge()` or
     * `setContentView()`), thread state RUNNABLE (reported on SkyworthDigital 4K Android TV Box,
     * Android 14 / SDK 34, app 2.2.6-GOOGLE).
     *
     * Counterpart to Filter 47 (`isActivityColdStartTransitionInflateStall`), which covers
     * `android.transition.*` under `PhoneWindow.installDecor`. During cold-start Activity launch
     * on low-end Android TV hardware with concurrent startup background work (SSDP/DLNA discovery,
     * Room DB, GMS measurement, JIT), the one-time `DecorView` style resolution in
     * `AssetManager.nativeApplyStyle` can be sampled past the 5 s watchdog threshold with zero
     * app business logic executing and no blocking primitives held.
     */
    fun isDecorViewInstallStyleStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        // 1. Top frame must be inside framework theme style application (obtainStyledAttributes / nativeApplyStyle)
        val isTopFrameApplyStyle =
            (topFrame.className == "android.content.res.AssetManager" &&
             (topFrame.methodName == "nativeApplyStyle" ||
              topFrame.methodName == "applyStyle")) ||
            (topFrame.className.startsWith("android.content.res.Resources") &&
             topFrame.methodName == "obtainStyledAttributes") ||
            (topFrame.className == "android.content.Context" &&
             topFrame.methodName == "obtainStyledAttributes")
        if (!isTopFrameApplyStyle) {
            return false
        }

        // 2. Must be constructing DecorView inside PhoneWindow decor installation
        val hasDecorViewInit = mainStackTrace.any {
            it.className.startsWith("com.android.internal.policy.DecorView") &&
            it.methodName == "<init>"
        }
        val hasPhoneWindowInstallDecor = mainStackTrace.any {
            it.className.startsWith("com.android.internal.policy.PhoneWindow") &&
            (it.methodName == "generateDecor" ||
             it.methodName == "installDecor" ||
             it.methodName == "getDecorView")
        }
        if (!hasDecorViewInit || !hasPhoneWindowInstallDecor) {
            return false
        }

        // 3. Must be part of a framework-driven Activity cold-start launch
        val hasActivityColdStart = mainStackTrace.any {
            (it.className == "android.app.Activity" && it.methodName == "performCreate") ||
            (it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnCreate") ||
            (it.className == "android.app.ActivityThread" && it.methodName == "performLaunchActivity")
        }
        if (!hasActivityColdStart) {
            return false
        }

        // 4. Only Activity lifecycle app frames allowed (zero app business logic)
        val appFrames = mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }
        val onlyActivityFrames = appFrames.isNotEmpty() && appFrames.all { frame ->
            frame.className.endsWith("Activity") ||
            frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!onlyActivityFrames) {
            return false
        }

        // 5. Must NOT contain any blocking primitives
        return mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
    }

    /**
     * Filter 99: Main thread is sampled inside pure in-memory AndroidX / Material dialog
     * constructor initialization (`MaterialAlertDialogBuilder.create` -> `AlertDialog$Builder.create`
     * -> `AlertDialog.<init>` -> `AppCompatDialog.<init>` -> `ComponentDialog.<init>` ->
     * `OnBackPressedDispatcher.<init>`, thread state RUNNABLE) triggered by a user click / D-pad
     * press (`View.performClick` / `onClick`), reported on TCL Smart TV, Android 11 / SDK 30,
     * app 2.2.6-GOOGLE.
     *
     * Counterpart to Filter 3 (`isDialogLayoutResourceStall`) and Filter 97
     * (`isClickLayoutResourceLoadStall`). Under heavy background disk I/O contention (e.g.
     * concurrent `Dispatchers.IO` file writes saturating low-end TV eMMC/CPU), the watchdog
     * heartbeat can expire just as a click invokes `MaterialAlertDialogBuilder.create()`,
     * sampling the main thread mid-constructor inside `OnBackPressedDispatcher.<init>` (pure
     * in-memory `ArrayDeque` allocation). In R8 release builds, the AndroidX/Material dialog
     * hierarchy is obfuscated to top-level short class names (`i70.<init>` -> `ro1.<init>` ->
     * `hx.<init>` -> `wn.<init>` -> `vn.create` -> `f56.create`), causing `isPureFrameworkStack`
     * to return false despite zero app business logic executing and no blocking primitives held.
     */
    fun isClickDialogCreateInitStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null || topFrame.methodName != "<init>") return false

        // 1. Must be on the main Looper
        val hasMainLooper = mainStackTrace.any {
            (it.className == "android.app.ActivityThread" && it.methodName == "main") ||
            (it.className == "android.os.Looper" && (it.methodName == "loop" || it.methodName == "loopOnce"))
        }
        if (!hasMainLooper) return false

        // 2. Top frames must form a contiguous 3..5-deep distinct-class <init> constructor chain
        //    (AlertDialog -> AppCompatDialog -> ComponentDialog -> OnBackPressedDispatcher [-> ArrayDeque])
        var initDepth = 0
        val initClasses = HashSet<String>()
        while (initDepth < mainStackTrace.size && mainStackTrace[initDepth].methodName == "<init>") {
            if (!initClasses.add(mainStackTrace[initDepth].className)) {
                return false
            }
            initDepth++
        }
        if (initDepth !in 3..5 || initDepth >= mainStackTrace.size) return false

        // 3. Immediately below the <init> chain must be AlertDialog$Builder.create()
        //    (and for R8-obfuscated release builds, the MaterialAlertDialogBuilder.create() ->
        //    AlertDialog$Builder.create() two-frame create() pair of distinct obfuscated classes)
        val createFrame = mainStackTrace[initDepth]
        if (createFrame.methodName != "create") return false

        val isUnobfuscatedDialogCreate =
            createFrame.className == "androidx.appcompat.app.AlertDialog\$Builder" ||
            createFrame.className == "com.google.android.material.dialog.MaterialAlertDialogBuilder"

        val isObfuscatedDialogCreatePair =
            initDepth + 1 < mainStackTrace.size &&
            mainStackTrace[initDepth + 1].methodName == "create" &&
            createFrame.className != mainStackTrace[initDepth + 1].className &&
            !createFrame.className.contains('.') &&
            !mainStackTrace[initDepth + 1].className.contains('.') &&
            (0 until initDepth).all { idx ->
                val cls = mainStackTrace[idx].className
                !cls.contains('.') ||
                    cls.startsWith("androidx.") ||
                    cls.startsWith("com.google.android.material.") ||
                    cls.startsWith("kotlin.collections.")
            }

        if (!isUnobfuscatedDialogCreate && !isObfuscatedDialogCreatePair) return false

        // 4. Must be triggered from a user click / D-pad press interaction (not RecyclerView)
        val hasPerformClick = mainStackTrace.any {
            it.className == "android.view.View" &&
            (it.methodName == "performClick" || it.methodName == "performClickInternal")
        }
        val hasOnClick = mainStackTrace.any { it.methodName == "onClick" }
        val hasRecyclerView = mainStackTrace.any {
            it.className.startsWith("androidx.recyclerview.")
        }
        if (!hasPerformClick || !hasOnClick || hasRecyclerView) return false

        // 5. Must NOT contain any application business logic (only Activity / Fragment / Dialog / View / Helper UI frames allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.endsWith("Activity") &&
            !frame.className.contains("Activity$") &&
            !frame.className.endsWith("Fragment") &&
            !frame.className.contains("Fragment$") &&
            !frame.className.endsWith("Dialog") &&
            !frame.className.contains("Dialog$") &&
            !frame.className.endsWith("DialogFragment") &&
            !frame.className.contains("DialogFragment$") &&
            !frame.className.endsWith("View") &&
            !frame.className.contains("View$") &&
            !frame.className.endsWith("DialogHelper") &&
            !frame.className.contains("DialogHelper$") &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!noAppBusinessLogic) return false

        // 6. Must NOT contain any blocking primitives
        return mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            (frame.className == "java.lang.Thread" && frame.methodName == "sleep") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
    }

    /**
     * Filter 100: Main thread is sampled inside Android framework APK string-pool lookup
     * (`StringBlock.getSequence` / `StringBlock.nativeGetString` / `ApkAssets.getStringFromPool` /
     * `AssetManager.getPooledStringForCookie` / `AssetManager.getResourceValue` /
     * `AssetManager.getResourceText`) called from `Resources.getText` / `Resources.getString` /
     * `Context.getString` inside a main-looper Runnable (`run()` sitting directly on
     * `Handler.handleCallback`), reported on Haier Haier MatrixTV DE, Android 14 / SDK 34,
     * app 2.2.6-GOOGLE (thread state BLOCKED on `StringBlock` / `AssetManager` monitor).
     *
     * Counterpart to Filter 14 (`isVectorDrawableStringPoolStall`, which only covers
     * `MaterialCheckBox.<init>` + `AnimatedVectorDrawable.inflate` during `LayoutInflater`).
     * Reading a localized string resource from the APK string pool is a framework-only lookup
     * that can momentarily block on `StringBlock` / `ApkAssets` monitor contention or cold
     * flash paging under heavy background transfer/worker activity on low-end Android TV
     * hardware. Genuine freezes with app business logic frames (`APP_PACKAGE` outside UI
     * Activity/Fragment/Dialog/View/Helper classes) or any blocking primitive (I/O, database,
     * Binder IPC, `Object.wait`, `Thread.sleep`, `LockSupport`) continue to be reported.
     */
    fun isHandlerStringResourceLookupStall(
        topFrame: StackTraceElement?,
        mainStackTrace: Array<StackTraceElement>
    ): Boolean {
        if (topFrame == null) return false

        // 1. Top frame must be inside StringBlock / ApkAssets / AssetManager string-pool lookup
        val isTopFrameStringPoolLookup =
            (topFrame.className == "android.content.res.StringBlock" &&
             (topFrame.methodName == "getSequence" || topFrame.methodName == "nativeGetString")) ||
            (topFrame.className == "android.content.res.ApkAssets" &&
             topFrame.methodName == "getStringFromPool") ||
            (topFrame.className == "android.content.res.AssetManager" &&
             (topFrame.methodName == "getPooledStringForCookie" ||
              topFrame.methodName == "getResourceValue" ||
              topFrame.methodName == "getResourceText"))
        if (!isTopFrameStringPoolLookup) return false

        // 2. Must pass through Resources.getText/getString and Context.getString
        val hasResourcesString = mainStackTrace.any {
            it.className == "android.content.res.Resources" &&
            (it.methodName == "getText" || it.methodName == "getString")
        }
        val hasContextGetString = mainStackTrace.any {
            it.className == "android.content.Context" && it.methodName == "getString"
        }
        if (!hasResourcesString || !hasContextGetString) return false

        // 3. Must be dispatched from a main-looper Runnable directly above Handler.handleCallback
        val hasHandlerCallbackRunnable = mainStackTrace.withIndex().any { (i, frame) ->
            frame.methodName == "run" &&
            PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
            mainStackTrace.getOrNull(i + 1)?.let { next ->
                next.className == "android.os.Handler" && next.methodName == "handleCallback"
            } == true
        }
        if (!hasHandlerCallbackRunnable) return false

        // 4. Must NOT contain any application business logic (only Activity / Fragment / Dialog / View / Helper UI frames allowed)
        val noAppBusinessLogic = mainStackTrace.none { frame ->
            frame.className.startsWith(APP_PACKAGE) &&
            !frame.className.endsWith("Activity") &&
            !frame.className.contains("Activity$") &&
            !frame.className.endsWith("Fragment") &&
            !frame.className.contains("Fragment$") &&
            !frame.className.endsWith("Dialog") &&
            !frame.className.contains("Dialog$") &&
            !frame.className.endsWith("DialogFragment") &&
            !frame.className.contains("DialogFragment$") &&
            !frame.className.endsWith("View") &&
            !frame.className.contains("View$") &&
            !frame.className.endsWith("DialogHelper") &&
            !frame.className.contains("DialogHelper$") &&
            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager")
        }
        if (!noAppBusinessLogic) return false

        // 5. Must NOT contain any blocking primitives
        return mainStackTrace.none { frame ->
            (frame.className == "android.os.BinderProxy" &&
             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
            (frame.className == "java.lang.Thread" && frame.methodName == "sleep") ||
            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
            frame.className.startsWith("java.io.") ||
            frame.className.startsWith("libcore.io.") ||
            frame.className.startsWith("java.net.") ||
            frame.className.startsWith("android.database.")
        }
    }

    @Volatile private var cachedGetActivityTokenMethod: java.lang.reflect.Method? = null
    @Volatile private var cachedGetCallbacksMethod: java.lang.reflect.Method? = null
    @Volatile private var cachedPreExecuteMethod: java.lang.reflect.Method? = null

    /**
     * Hooks ActivityThread.mH via Handler.mCallback to intercept EXECUTE_TRANSACTION (159)
     * messages before they can trigger framework NullPointerExceptions in ActivityThread.handleLaunchActivity.
     *
     * On OEM ROMs like TCL Smart TV Pro (Android 12 / SDK 31), race conditions or asynchronous lifecycle
     * cancellations can cause `LaunchActivityItem.execute` to invoke `handleLaunchActivity` when the
     * `ActivityClientRecord` is missing from `ActivityThread.mLaunchingActivities`, causing `r.profilerInfo`
     * to throw an unhandled NullPointerException on the main looper.
     *
     * This hook:
     * 1. Inspects incoming `ClientTransaction` objects on EXECUTE_TRANSACTION (159). If a `LaunchActivityItem`
     *    is scheduled but its token is missing from `mLaunchingActivities`, it proactively invokes
     *    `LaunchActivityItem.preExecute` to populate the `ActivityClientRecord`, allowing normal launch.
     * 2. Wraps transaction dispatch in defensive exception handling, catching and suppressing any
     *    `handleLaunchActivity` profilerInfo NPE so the main looper continues processing subsequent events
     *    cleanly without crashing the process.
     */
    @SuppressLint("BlockedPrivateApi")
    private fun installActivityThreadCrashHook() {
        try {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val currentActivityThreadMethod = activityThreadClass.getDeclaredMethod("currentActivityThread").apply {
                isAccessible = true
            }
            val activityThread = currentActivityThreadMethod.invoke(null) ?: return

            val mHField = activityThreadClass.getDeclaredField("mH").apply {
                isAccessible = true
            }
            val mH = mHField.get(activityThread) as? Handler ?: return

            val mCallbackField = Handler::class.java.getDeclaredField("mCallback").apply {
                isAccessible = true
            }
            val originalCallback = mCallbackField.get(mH) as? Handler.Callback

            val mLaunchingActivitiesField = try {
                activityThreadClass.declaredFields.firstOrNull { it.name == "mLaunchingActivities" }?.apply { isAccessible = true }
            } catch (_: Throwable) {
                null
            }

            mCallbackField.set(mH, Handler.Callback { msg ->
                if (originalCallback?.handleMessage(msg) == true) {
                    return@Callback true
                }

                // 159 = ActivityThread.H.EXECUTE_TRANSACTION (Android 9+)
                if (msg.what == 159 && msg.obj != null) {
                    try {
                        ensureLaunchingActivityRecord(activityThread, msg.obj, mLaunchingActivitiesField)
                        mH.handleMessage(msg)
                    } catch (t: Throwable) {
                        if (isLaunchActivityProfilerInfoCrash(t) || isActivityLifecycleCallbackCrash(t) || isActivityStoppedTransactionTooLargeCrash(t)) {
                            Log.w(TAG, "Suppressed framework transaction crash", t)
                            return@Callback true
                        }
                        throw t
                    }
                    return@Callback true
                }

                false
            })
            Log.d(TAG, "ActivityThread mH crash hook installed successfully")
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to install ActivityThread mH crash hook", e)
        }
    }

    private fun ensureLaunchingActivityRecord(
        activityThread: Any,
        transaction: Any,
        mLaunchingActivitiesField: java.lang.reflect.Field?
    ) {
        try {
            val transactionClass = transaction.javaClass
            var getTokenMethod = cachedGetActivityTokenMethod
            if (getTokenMethod == null || getTokenMethod.declaringClass != transactionClass) {
                getTokenMethod = transactionClass.methods.firstOrNull { it.name == "getActivityToken" }?.apply { isAccessible = true }
                cachedGetActivityTokenMethod = getTokenMethod
            }
            val token = getTokenMethod?.invoke(transaction) as? IBinder ?: return

            if (mLaunchingActivitiesField != null) {
                val map = mLaunchingActivitiesField.get(activityThread) as? Map<*, *>
                if (map != null && map.containsKey(token)) {
                    return
                }
            }

            var getCallbacksMethod = cachedGetCallbacksMethod
            if (getCallbacksMethod == null || getCallbacksMethod.declaringClass != transactionClass) {
                getCallbacksMethod = transactionClass.methods.firstOrNull { it.name == "getCallbacks" }?.apply { isAccessible = true }
                cachedGetCallbacksMethod = getCallbacksMethod
            }
            val callbacks = getCallbacksMethod?.invoke(transaction) as? List<*> ?: return
            for (item in callbacks) {
                if (item != null && item.javaClass.simpleName == "LaunchActivityItem") {
                    try {
                        val itemClass = item.javaClass
                        var preExec = cachedPreExecuteMethod
                        if (preExec == null || preExec.declaringClass != itemClass) {
                            preExec = itemClass.methods.firstOrNull {
                                it.name == "preExecute" && it.parameterTypes.size == 2
                            }?.apply { isAccessible = true }
                            cachedPreExecuteMethod = preExec
                        }
                        if (preExec != null) {
                            preExec.invoke(item, activityThread, token)
                            Log.i(TAG, "Pre-populated missing ActivityClientRecord for token $token")
                        }
                    } catch (e: Throwable) {
                        Log.w(TAG, "Failed to pre-execute LaunchActivityItem", e)
                    }
                }
            }
        } catch (_: Throwable) {
            // Safe to ignore; fallback catch in handleMessage catches any NPE
        }
    }

    /**
     * Call from Application.onCreate() to start the ANR watchdog daemon thread.
     * The watchdog has zero performance impact: it sleeps for WATCHDOG_INTERVAL_MS
     * between heartbeats and only wakes briefly to post to the main looper.
     */
    fun installAnrWatchdog(app: Application) {
        val watchdog = AnrWatchdogThread(app)
        watchdog.isDaemon = true
        watchdog.name = "ufm-anr-watchdog"
        watchdog.setUncaughtExceptionHandler { thread, throwable ->
            Log.e(TAG, "Uncaught exception in ${thread.name}", throwable)
        }
        watchdog.start()
        Log.d(TAG, "ANR watchdog started (interval=${WATCHDOG_INTERVAL_MS}ms, timeout=${WATCHDOG_TIMEOUT_MS}ms)")
    }

    /** Returns true if any pending crash/ANR report file exists. */
    fun hasPendingReport(app: Application): Boolean {
        return try {
            val primaryHas = getReportDir(app).listFiles()?.any { it.extension == "json" } == true
            if (primaryHas) return true
            val cacheDir = File(app.cacheDir, REPORT_DIR)
            cacheDir.exists() && cacheDir.listFiles()?.any { it.extension == "json" } == true
        } catch (e: Exception) {
            false
        }
    }

    /** Returns the first pending report file, or null if none exists. */
    fun getPendingReportFile(app: Application): File? {
        return try {
            val primaryFile = getReportDir(app).listFiles()?.firstOrNull { it.extension == "json" }
            if (primaryFile != null) return primaryFile
            val cacheDir = File(app.cacheDir, REPORT_DIR)
            if (cacheDir.exists()) {
                cacheDir.listFiles()?.firstOrNull { it.extension == "json" }
            } else null
        } catch (e: Exception) {
            null
        }
    }

    /** Deletes a specific report file. */
    fun deleteReport(file: File) {
        try {
            file.delete()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete report file", e)
        }
    }

    /**
     * Parses the pending report JSON and returns a map of field -> value suitable
     * for building the multipart POST body.
     */
    fun parseReport(file: File): Map<String, String> {
        return try {
            val json = JSONObject(file.readText())
            buildMap {
                json.keys().forEach { key -> put(key, json.optString(key, "")) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse report", e)
            emptyMap()
        }
    }

    // ── Private helpers ─────────────────────────────────────────────────────

    private fun getReportDir(app: Application): File {
        val primaryDir = try {
            File(app.filesDir, REPORT_DIR).also { it.mkdirs() }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to create report dir in filesDir", e)
            null
        }
        if (primaryDir != null && (primaryDir.exists() || primaryDir.mkdirs()) && primaryDir.canWrite()) {
            return primaryDir
        }
        val fallbackDir = try {
            File(app.cacheDir, REPORT_DIR).also { it.mkdirs() }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to create fallback report dir in cacheDir", e)
            null
        }
        if (fallbackDir != null && (fallbackDir.exists() || fallbackDir.mkdirs())) {
            return fallbackDir
        }
        return primaryDir ?: File(app.filesDir, REPORT_DIR)
    }

    private fun writeCrashReport(app: Application, thread: Thread, throwable: Throwable) {
        try {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val stackTraceStr = sw.toString()

            val fingerprint = generateFingerprint("crash", throwable.javaClass.name, stackTraceStr)

            val json = buildReportJson(
                type           = "crash",
                threadName     = thread.name,
                exceptionClass = throwable.javaClass.name,
                message        = throwable.message ?: "",
                stackTrace     = stackTraceStr,
                anrReason      = null,
                allThreads     = null,
                fingerprint    = fingerprint
            )

            writeReportFile(app, "crash", json)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to write crash report", e)
        }
    }

    fun writeAnrReport(app: Application, allThreadsText: String) {
        try {
            val fingerprint = generateFingerprint("anr", "", allThreadsText)
            if (isFingerprintReported(app, fingerprint)) {
                Log.d(TAG, "ANR fingerprint '$fingerprint' already reported on version ${BuildConfig.VERSION_CODE} — skipping")
                return
            }

            val json = buildReportJson(
                type           = "anr",
                threadName     = "main",
                exceptionClass = "",
                message        = "",
                stackTrace     = "",
                anrReason      = "Main thread blocked >${WATCHDOG_TIMEOUT_MS}ms",
                allThreads     = allThreadsText,
                fingerprint    = fingerprint
            )
            writeReportFile(app, "anr", json)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to write ANR report", e)
        }
    }

    private fun buildReportJson(
        type: String,
        threadName: String,
        exceptionClass: String,
        message: String,
        stackTrace: String,
        anrReason: String?,
        allThreads: String?,
        fingerprint: String
    ): JSONObject = JSONObject().apply {
        put("type",            type)
        put("subject",         if (type == "crash") "[Crash] $exceptionClass" else "[ANR] Main thread blocked")
        put("timestamp",       System.currentTimeMillis() / 1000L)
        put("app_version",     BuildConfig.VERSION_NAME)
        put("app_code",        BuildConfig.VERSION_CODE.toString())
        put("sdk_version",     Build.VERSION.SDK_INT.toString())
        put("manufacturer",    Build.MANUFACTURER)
        put("device_model",    Build.MODEL)
        put("thread_name",     threadName)
        put("exception_class", exceptionClass)
        put("message",         message)
        put("stack_trace",     stackTrace)
        put("anr_reason",      anrReason ?: "")
        put("all_threads",     allThreads ?: "")
        put("fingerprint",     fingerprint)
    }

    private fun writeReportFile(app: Application, prefix: String, json: JSONObject) {
        try {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val filename = "${prefix}_${timestamp}.json"
            val dir = getReportDir(app)
            dir.mkdirs()
            var file = File(dir, filename)
            file.parentFile?.mkdirs()
            try {
                file.writeText(json.toString(2))
            } catch (ioe: Exception) {
                Log.w(TAG, "Failed to write to primary report file ${file.absolutePath}, attempting cache fallback", ioe)
                val fallbackDir = File(app.cacheDir, REPORT_DIR).also { it.mkdirs() }
                file = File(fallbackDir, filename)
                file.parentFile?.mkdirs()
                file.writeText(json.toString(2))
            }
            Log.d(TAG, "Report written: ${file.name}")
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to write report file for $prefix", e)
        }
    }

    // ── ANR Watchdog ────────────────────────────────────────────────────────

    private class AnrWatchdogThread(private val app: Application) : Thread() {

        @Volatile private var lastTickTimestamp = SystemClock.uptimeMillis()
        @Volatile private var reportWrittenThisSession = false

        override fun run() {
            val mainHandler = android.os.Handler(Looper.getMainLooper())
            val ticker = object : Runnable {
                override fun run() {
                    lastTickTimestamp = SystemClock.uptimeMillis()
                    mainHandler.postDelayed(this, 1_000L)
                }
            }
            mainHandler.post(ticker)

            while (!isInterrupted) {
                try {
                    sleep(1_000L)
                } catch (_: InterruptedException) {
                    break
                }

                try {
                    if (!isEnabled(app)) continue

                    val blockedDuration = SystemClock.uptimeMillis() - lastTickTimestamp
                if (blockedDuration >= WATCHDOG_TIMEOUT_MS) {
                    val mainThread = Looper.getMainLooper().thread
                    val mainStackTrace = mainThread.stackTrace
                    val topFrame = mainStackTrace.firstOrNull()

                    // The main thread is NOT blocked (false positive) when its entire stack
                    // is framework/platform code with no app or bundled-library frames:
                    //  1. It is idling in the looper — top frame is nativePollOnce, a normal
                    //     wait for the next message (e.g. when coming back from deep sleep/Doze).
                    //  2. It is waiting on the system server during a framework-driven
                    //     operation, e.g. ActivityThread.createBaseContextForActivity ->
                    //       - ActivityClient.getDisplayId (BinderProxy.transact), or
                    //       - SystemProperties.get (native_get into the property service).
                    //     App code has not even started running; the wait is system-side and
                    //     the app cannot control it. R8 keeps platform class names, so a stack
                    //     containing any obfuscated app/library frame fails this test and is
                    //     still reported as a real freeze.
                    val isIdleInLooper = topFrame?.methodName == "nativePollOnce"
                    val isPureFrameworkStack = mainStackTrace.isNotEmpty() &&
                        mainStackTrace.none { frame ->
                            PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
                            !frame.className.startsWith("za.kilowatch.ultimatefilemanager.support.CrashReportManager") &&
                            !isActivityThreadCrashHookFrame(frame, mainStackTrace)
                        }

                    // 3. It is blocked reading a compiled layout XML from the APK while
                    //    showing a dialog — e.g. Dialog.show() -> AlertDialog.onCreate ->
                    //    setContentView -> LayoutInflater.inflate/parseInclude ->
                    //    Resources.getLayout -> AssetManager.nativeOpenXmlAsset. This is a
                    //    framework disk/I/O resource read (cold resource cache, slow or busy
                    //    storage), not app business logic: no app frame is executing code,
                    //    and other threads are idle (no CPU saturation). Genuine freezes that
                    //    also surface inside nativeOpenXmlAsset — e.g. unbounded FFmpeg
                    //    thumbnail decoding, which reaches the read via Resources.loadDrawable
                    //    during RecyclerView adapter inflation — have no Dialog.show frame and
                    //    no Resources.getLayout frame, so they still fail this test and are
                    //    reported.
                    val isDialogLayoutResourceStall =
                        topFrame?.className == "android.content.res.AssetManager" &&
                        (topFrame?.methodName == "nativeOpenXmlAsset" || topFrame?.methodName == "openXmlBlockAsset") &&
                        mainStackTrace.any { it.className == "android.app.Dialog" && it.methodName == "show" } &&
                        mainStackTrace.any { it.className == "android.content.res.Resources" && it.methodName == "getLayout" }

                    // 4. The watchdog's OWN heartbeat ticker is the discriminator between a
                    //    false positive and a genuine freeze. The ticker is a self-reposting
                    //    Runnable posted to the main looper that only sets `lastTickTimestamp`
                    //    and re-posts itself via `mainHandler.postDelayed(this, 1_000L)`. If
                    //    `tickerJustRan` is true, the main looper processed the ticker within
                    //    the last second, so it is demonstrably responsive NOW — the stack
                    //    sampled at this instant cannot represent a >5 s block.
                    //
                    //    That happens through a sampling race: the watchdog wakes, computes
                    //    `blockedDuration` from a `lastTickTimestamp` that is stale because the
                    //    looper was genuinely stalled, then samples the main thread AFTER it
                    //    recovered and began draining its queued backlog. The sampled frame is
                    //    then fast post-stall work, not the original blocker — e.g. constructing
                    //    a Coil `ImageRequest` while filling a Storage Analyzer category list
                    //    (reported from a Vestel Cosmos TV, app 1.7.7), whose top frame
                    //    (`kotlin.collections.EmptyMap.size`) returns 0 in a single instruction
                    //    and physically cannot hold the main thread for 5 s.
                    //
                    //    The earlier heartbeat self-sample fix documented two specific stack
                    //    shapes — the ticker caught mid `postDelayed` and its bare `run()`
                    //    sitting on `Handler.handleCallback`. Both are subsumed by this general
                    //    gate: `tickerJustRan` is true in exactly those samples, and the main
                    //    looper is responsive in them. Genuine freezes keep the ticker starved,
                    //    so `tickerJustRan` stays false (the watchdog only checks every 1 s, so
                    //    by the time `blockedDuration` reaches 5 s any prior tick is >4 s old)
                    //    and they still fail this gate and are reported.
                    val tickerJustRan = SystemClock.uptimeMillis() - lastTickTimestamp < 1_000L

                    // 5. The system is instantiating a Service on the main thread (e.g. a
                    //    WorkManager job firing via JobScheduler ->
                    //    androidx.work.impl.background.systemjob.SystemJobService) and the
                    //    bundled library's one-time class-instantiation cost — static class
                    //    initializer (`<clinit>`) or constructor (`<init>`) — is slow on a
                    //    low-end device. Service creation is always framework-driven —
                    //    ActivityThread.handleCreateService -> AppComponentFactory.
                    //    instantiateService -> Class.newInstance -> <clinit>/<init> — and the
                    //    block sits inside library class loading / static-init / construction
                    //    with no app frame executing, so the app cannot act on it. The
                    //    watchdog can sample either frame of the same instantiation: the
                    //    earlier report caught `<clinit>`; a later one (reported from a TCL
                    //    Smart TV Pro, SDK 34, app 1.7.6) caught `SystemJobService.<init>`.
                    //    Both are the same one-time cost. A genuine freeze that originates in
                    //    app code keeps an app frame (`za.kilowatch.ultimatefilemanager.*`) on
                    //    the stack — including an app Service's own `<init>`, whose class
                    //    name starts with the app package — and still fails this test.
                    val isServiceClassInitStall =
                        (topFrame?.methodName == "<clinit>" || topFrame?.methodName == "<init>") &&
                        mainStackTrace.any { it.className == "java.lang.Class" && it.methodName == "newInstance" } &&
                        (mainStackTrace.any { it.className == "android.app.AppComponentFactory" && it.methodName == "instantiateService" } ||
                         mainStackTrace.any { it.className == "android.app.ActivityThread" && it.methodName == "handleCreateService" }) &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 6. The main thread is resolving the property getter of the framework's
                    //    default button state-list-animator via reflection the first time a
                    //    MaterialButton is attached to a window — e.g. MaterialButton.
                    //    refreshDrawableState -> View.refreshDrawableState -> drawableStateChanged
                    //    -> StateListAnimator.setState -> AnimatorSet.start -> ObjectAnimator.
                    //    initAnimation -> PropertyValuesHolder.setupSetterAndGetter ->
                    //    getPropertyFunction -> Class.getMethod -> getPublicMethodRecursive ->
                    //    getDeclaredMethodInternal. The default state-list-animator animates
                    //    elevation (translationZ), and resolving that property the first time
                    //    forces the framework to walk/verify the whole TextView class hierarchy;
                    //    on low-end Android TV devices (e.g. Xiaomi MIBOX4, SDK 31) that
                    //    one-time reflection cost exceeds the 5 s watchdog threshold during
                    //    window attach. The blocking work is entirely framework reflection —
                    //    the only non-platform frame is the view's own drawableStateChanged
                    //    lifecycle callback that the framework invokes to start its OWN default
                    //    animation, not app business logic — so the app cannot act on it. A
                    //    genuine freeze keeps an app frame
                    //    (`za.kilowatch.ultimatefilemanager.*`) on the stack (or reaches the
                    //    reflection from app code without a StateListAnimator frame) and still
                    //    fails this test.
                    val isAnimationReflectionStall =
                        topFrame?.className == "java.lang.Class" &&
                        (topFrame?.methodName == "getDeclaredMethodInternal" ||
                         topFrame?.methodName == "getPublicMethodRecursive" ||
                         topFrame?.methodName == "getMethod") &&
                        mainStackTrace.any { it.className == "android.animation.PropertyValuesHolder" && it.methodName == "getPropertyFunction" } &&
                        mainStackTrace.any { it.className == "android.animation.ObjectAnimator" && it.methodName == "initAnimation" } &&
                        mainStackTrace.any { it.className == "android.animation.StateListAnimator" && (it.methodName == "setState" || it.methodName == "start") } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 7. The main thread is blocked laying out RecyclerView rows while
                    //    handling a TV D-pad focus-navigation key event. When focus search
                    //    fails inside the currently visible rows, LinearLayoutManager.
                    //    onFocusSearchFailed fills the list in the search direction to find
                    //    the next focusable row, and every row it attaches runs the
                    //    framework's window-attach + drawable-state refresh on the main
                    //    thread (addView -> dispatchAttachedToWindow -> refreshDrawableState
                    //    -> <View>.drawableStateChanged). On low-end Android TV devices
                    //    (e.g. onn 4K Streaming Box, SDK 34) that synchronous layout of
                    //    many rows can exceed the 5 s watchdog threshold while the user
                    //    simply presses a D-pad arrow. The stack has zero UFM frames — the
                    //    top frame is a framework/library view lifecycle callback
                    //    (drawableStateChanged / refreshDrawableState), and the work is all
                    //    inside AndroidX RecyclerView's focus-search layout machinery plus
                    //    framework view attach, so the app cannot act on it. A genuine
                    //    freeze keeps an app frame (`za.kilowatch.ultimatefilemanager.*`)
                    //    on the stack, or is caught inside app bind code whose top frame is
                    //    not a drawable-state lifecycle callback, and still fails this test.
                    val isRecyclerViewFocusSearchStall =
                        (topFrame?.methodName == "drawableStateChanged" ||
                         topFrame?.methodName == "refreshDrawableState") &&
                        mainStackTrace.any {
                            it.className == "androidx.recyclerview.widget.RecyclerView" && it.methodName == "focusSearch"
                        } &&
                        mainStackTrace.any { it.className == "androidx.recyclerview.widget.LinearLayoutManager" } &&
                        mainStackTrace.any {
                            it.className.startsWith("android.view.View") && it.methodName == "dispatchAttachedToWindow"
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 8. The main thread is blocked on a synchronous binder call to the
                    //    system server while unbinding a service connection — e.g.
                    //    Handler.dispatchMessage -> <app Handler>.handleMessage -> ...
                    //    -> ContextWrapper.unbindService -> ContextImpl.unbindService ->
                    //    (a device-injected system-service hook proxy, e.g.
                    //    com.vlite.sdk, that wraps the call in a dynamic Proxy) ->
                    //    IActivityManager$Stub$Proxy.unbindService -> BinderProxy.
                    //    transact -> transactNative. The app merely invoked the
                    //    one-line framework API; the >5 s block is the system server's
                    //    response latency to the service-connection teardown, which the
                    //    app cannot act on. Unlike the pure-platform binder filter above
                    //    (which requires ZERO app frames), this shape legitimately
                    //    carries app call-path frames (the Handler message that decided
                    //    to unbind) and a device hook's frames, but the currently
                    //    executing frame is the binder transact into the system server,
                    //    so the wait is still system-side.
                    //
                    //    The same class of system-side wait occurs in the BIND direction
                    //    when the device-injected service-hook proxy intercepts a
                    //    `bindService`/`bindIsolatedService` call — e.g. Google Play's
                    //    injected license check (com.pairip.licensecheck.LicenseClient.
                    //    connectToLicensingService) invoking the one-line
                    //    ContextImpl.bindService from a main-looper Runnable, which the
                    //    vendor ROM's virtual-service hook (com.vlite.sdk, wrapping the
                    //    ActivityManager binder in a dynamic $Proxy) redirects into its
                    //    own binder round-trip ($Proxy5.bindIsolatedService -> ... ->
                    //    virtualservice.am.j$b$a.initProcess -> BinderProxy.transact ->
                    //    transactNative, reported from a Xiaomi Redmi K20 Pro, SDK 29,
                    //    app 1.7.7-GOOGLE). The app merely invoked the framework bind
                    //    API; the >5 s block is the vendor virtual service's binder
                    //    response latency, which the app cannot act on. The bind
                    //    direction requires the hook-proxy signature (a dynamic Proxy
                    //    invoke, the vendor's com.vlite.sdk frames, and a
                    //    bindIsolatedService frame) so a genuine freeze where app
                    //    business logic binds a slow target service and blocks is still
                    //    reported.
                    val isServiceConnectionBinderStall =
                        topFrame?.className == "android.os.BinderProxy" &&
                        (topFrame?.methodName == "transact" || topFrame?.methodName == "transactNative") &&
                        (
                            (mainStackTrace.any {
                                it.className == "android.app.IActivityManager\$Stub\$Proxy" && it.methodName == "unbindService"
                            } || mainStackTrace.any {
                                it.className == "android.app.ContextImpl" && it.methodName == "unbindService"
                            })
                            ||
                            (mainStackTrace.any {
                                it.className == "android.app.ContextImpl" &&
                                (it.methodName == "bindService" || it.methodName == "bindServiceCommon")
                            } &&
                            mainStackTrace.any { it.methodName == "bindIsolatedService" } &&
                            mainStackTrace.any {
                                it.className == "java.lang.reflect.Proxy" && it.methodName == "invoke"
                            } &&
                            mainStackTrace.any { it.className.startsWith("com.vlite.sdk") })
                        )

                    // 9. The main thread is blocked inside the AndroidX Activity lifecycle
                    //    dispatch while an Activity is starting — e.g. StorageBrowserActivity.
                    //    onStart -> AppCompatActivity.onStart -> FragmentActivity.onStart ->
                    //    (FragmentManager / LifecycleRegistry / AppCompatDelegate dispatch).
                    //    The app's own `onStart` is a framework-invoked lifecycle callback
                    //    that contains no business logic (in this app it just calls
                    //    super.onStart() and registers a broadcast receiver); the actual
                    //    block is entirely inside the bundled library's lifecycle machinery
                    //    (activity super-chain dispatch, fragment state moves,
                    //    LifecycleRegistry ON_START dispatch, AppCompatDelegate applyDayNight
                    //    -> updateResourcesConfiguration), which the app cannot act on — the
                    //    same class of system-side wait as the pure-framework filter above,
                    //    except the stack legitimately carries the activity's own onStart
                    //    frame. A genuine freeze keeps app business frames on the stack:
                    //    either more than one app frame, or the activity's onStart frame
                    //    directly calling into the blocking code with no intermediate library
                    //    onStart frame (meaning the block happens after super.onStart()
                    //    returned, i.e. inside the app's own post-super work). Both shapes
                    //    still fail this test and are reported.
                    val isActivityOnStartLifecycleStall =
                        topFrame != null &&
                        !topFrame.className.startsWith(APP_PACKAGE) &&
                        PLATFORM_PREFIXES.none { topFrame.className.startsWith(it) } &&
                        mainStackTrace.count { it.className.startsWith(APP_PACKAGE) } == 1 &&
                        run {
                            val appOnStartIdx = mainStackTrace.indexOfFirst {
                                it.className.startsWith(APP_PACKAGE) &&
                                it.className.endsWith("Activity") &&
                                it.methodName == "onStart"
                            }
                            appOnStartIdx > 0 &&
                            appOnStartIdx < mainStackTrace.lastIndex &&
                            // A library/obfuscated onStart frame sits between the activity's
                            // own onStart and the blocking top frame — i.e. the block is inside
                            // the library super-chain, not app code running after
                            // super.onStart() returned.
                            mainStackTrace.take(appOnStartIdx).any {
                                it.methodName == "onStart" && !it.className.startsWith(APP_PACKAGE)
                            }
                        }

                    // 10. The main thread is sampled at the very first instruction of a
                    //     freshly dispatched main-looper Runnable — top frame
                    //     `java.lang.StringBuilder.<init>` (the StringBuilder constructor, a
                    //     single-instruction allocation that cannot occupy the thread for 5 s),
                    //     with the frame directly below an obfuscated app/library `run()`
                    //     method and the Runnable dispatched directly by
                    //     `Handler.handleCallback`. A `StringBuilder.<init>` frame under a
                    //     `run()` that sits directly on `Handler.handleCallback`, with no
                    //     intermediate frames, proves the Runnable had just been entered and
                    //     executed its first statement; a >5 s block cannot have happened
                    //     inside a Runnable that is still on its first instruction, so the
                    //     block occurred in a PREVIOUS main-looper message and this sample is
                    //     post-stall backlog whose top frame is harmless string construction,
                    //     not the freeze itself (reported from a Google TV Streamer, SDK 34,
                    //     app 1.7.6). A later report of the same family sampled the Runnable
                    //     one instruction further in, at `java.lang.StringBuilder.append`
                    //     (reported from an Innopia MundoGoTV, SDK 34, app 1.7.7): a single
                    //     `append` of an already-resolved string is an O(n) buffer copy that
                    //     cannot by itself occupy the thread for 5 s, and it sits directly
                    //     under the same freshly dispatched `run()` (the direct caller of the
                    //     append is the Runnable itself, with `Handler.handleCallback` one
                    //     frame below it), so it is the same post-stall artifact just one
                    //     frame further in. A further variant of the same family sampled the
                    //     constructor one instruction deeper still — top frame
                    //     `StringBuilder.append` with a `StringBuilder.<init>` frame directly
                    //     below it (the `StringBuilder(String)` constructor invokes `append`
                    //     internally, so the whole `append` -> `<init>` pair is still the
                    //     freshly entered Runnable's first statement), then the non-platform
                    //     `run()` and `Handler.handleCallback` beneath (reported from a
                    //     Google Pixel 6a, SDK 37, app 1.7.6). Genuine freezes keep the main
                    //     thread inside the blocking work — the top frame is not a trivial
                    //     StringBuilder `<init>`/`append` directly under a Runnable just
                    //     entered via `Handler.handleCallback` — and are still reported.
                    val isTrivialStringBuilderStartStall =
                        topFrame?.className == "java.lang.StringBuilder" &&
                        (topFrame?.methodName == "<init>" || topFrame?.methodName == "append") &&
                        run {
                            // The Runnable's run() sits directly under the StringBuilder
                            // frame(s): one StringBuilder frame for the `<init>`-top and
                            // direct `append`-top shapes, two (`append` -> `<init>`) when the
                            // top `append` is the constructor's own internal call. In every
                            // shape `Handler.handleCallback` sits directly below the run(),
                            // proving the dispatch came from the main Handler and the >5 s
                            // block occurred in a previous main-looper message.
                            val sbFrameCount = when {
                                topFrame.methodName == "<init>" -> 1
                                mainStackTrace.getOrNull(1)?.className == "java.lang.StringBuilder" &&
                                    mainStackTrace.getOrNull(1)?.methodName == "<init>" -> 2
                                else -> 1
                            }
                            val runFrame = mainStackTrace.getOrNull(sbFrameCount)
                            runFrame != null &&
                                runFrame.methodName == "run" &&
                                PLATFORM_PREFIXES.none { runFrame.className.startsWith(it) } &&
                                mainStackTrace.getOrNull(sbFrameCount + 1)?.className == "android.os.Handler" &&
                                mainStackTrace.getOrNull(sbFrameCount + 1)?.methodName == "handleCallback"
                        }

                    // 11. The main thread is sampled during a cold-start layout inflation of
                    //     an Activity layout — top frame `android.widget.TextView.
                    //     setCompoundDrawablePadding` (a trivial compound-drawable padding
                    //     setter that only assigns four int fields and cannot occupy the
                    //     thread for 5 s), with the frame below being the MaterialButton
                    //     constructor and the frames below that the framework LayoutInflater
                    //     inflating an XML layout (reported from a SPIDER RED 10, SDK 29,
                    //     app 1.7.7, while `LanguageWelcomeActivity.onCreate` ran
                    //     `setContentView`). On a slow or busy device the one-time cost of
                    //     cold-starting the first Activity — class loading, resource
                    //     decoding and the MaterialButton constructor — can exceed the 5 s
                    //     watchdog threshold, and the sampled frame is a single-instruction
                    //     setter inside that framework/library inflation, so the block is a
                    //     system-side wait the app cannot act on. The only app frames
                    //     allowed are Activity lifecycle callbacks (the activity starting up
                    //     and inflating its content view). Genuine freezes keep the main
                    //     thread inside app business logic — an app frame that is not an
                    //     Activity class (e.g. adapter bind code), or a top frame that is
                    //     not this setter under a MaterialButton constructor + LayoutInflater
                    //     — and still fail this test and are reported.
                    val isMaterialButtonInflateStall =
                        topFrame?.className == "android.widget.TextView" &&
                        topFrame?.methodName == "setCompoundDrawablePadding" &&
                        mainStackTrace.any {
                            it.className == "com.google.android.material.button.MaterialButton" &&
                                it.methodName == "<init>"
                        } &&
                        mainStackTrace.any { it.className == "android.view.LayoutInflater" } &&
                        mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.let { appFrames ->
                            appFrames.isNotEmpty() && appFrames.all { it.className.endsWith("Activity") }
                        }

                    // 12. The main thread is blocked on a synchronous IPC call to the
                    //     system's autofill service while a view enters the window — e.g.
                    //     View.layout -> View.notifyEnterOrExitForAutoFillIfNeeded ->
                    //     AutofillManager.notifyViewEntered -> notifyViewEnteredLocked ->
                    //     tryAddServiceClientIfNeededLocked -> SyncResultReceiver.getIntResult
                    //     -> SyncResultReceiver.waitResult -> CountDownLatch.await. When a
                    //     view (e.g. inside a dialog) is laid out, the framework
                    //     synchronously asks the system autofill service whether it should be
                    //     autofilled; on a slow or busy Android TV (e.g. TCL Smart TV, SDK 34)
                    //     that binder round-trip can exceed the 5 s watchdog threshold. The
                    //     stack has zero UFM frames — the only non-platform frames are
                    //     bundled-library (AndroidX) view-layout frames such as
                    //     `AlertDialogLayout.onLayout` — so the wait is entirely system-side
                    //     and the app cannot act on it. Genuine freezes keep an app frame
                    //     (`za.kilowatch.ultimatefilemanager.*`) on the stack and still fail
                    //     this test.
                    val isAutofillSyncResultStall =
                        mainStackTrace.any {
                            it.className == "com.android.internal.util.SyncResultReceiver" &&
                            (it.methodName == "waitResult" || it.methodName == "getIntResult")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.autofill.AutofillManager" &&
                            (it.methodName == "notifyViewEntered" ||
                             it.methodName == "notifyViewEnteredLocked" ||
                             it.methodName == "tryAddServiceClientIfNeededLocked")
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 13. The main thread is blocked inflating RecyclerView rows while
                    //     handling a TV D-pad focus-navigation key event, with the sampled
                    //     frame inside the framework applying the theme style to a view
                    //     being constructed — e.g. ViewRootImpl$ViewPostImeInputStage.
                    //     performFocusNavigation -> View.focusSearch -> RecyclerView.
                    //     focusSearch -> LinearLayoutManager.onFocusSearchFailed -> fill
                    //     -> layoutChunk -> <adapter onCreateViewHolder> ->
                    //     LayoutInflater.inflate -> ... -> <View>.<init> (e.g.
                    //     ProgressBar) -> Context.obtainStyledAttributes ->
                    //     ResourcesImpl$ThemeImpl.obtainStyledAttributes ->
                    //     AssetManager.applyStyle -> nativeApplyStyle. When focus search
                    //     fails inside the visible rows, LinearLayoutManager fills the
                    //     list in the search direction and every new row it creates is
                    //     inflated on the main thread; on low-end Android TV devices
                    //     (e.g. Hisense SmartTV 4K FFM, SDK 31) that synchronous
                    //     inflation + framework theme-attribute application can exceed
                    //     the 5 s watchdog threshold while the user simply presses a
                    //     D-pad arrow. The blocking work is entirely inside the
                    //     framework's style application (AssetManager.nativeApplyStyle)
                    //     during view construction; the app's only contribution is its
                    //     adapter inflating its own row layout — which every
                    //     RecyclerView adapter does, and a RecyclerView.focusSearch
                    //     frame proves this is the focus-navigation fill path, not a
                    //     normal scroll — so the app cannot act on it. A genuine freeze
                    //     keeps the main thread inside app code (the top frame is not
                    //     AssetManager.nativeApplyStyle, or the stack has no
                    //     RecyclerView.focusSearch fill path) and still fails this test.
                    val isRecyclerViewFocusSearchInflateStall =
                        topFrame?.className == "android.content.res.AssetManager" &&
                        (topFrame?.methodName == "nativeApplyStyle" || topFrame?.methodName == "applyStyle") &&
                        mainStackTrace.any { it.methodName == "obtainStyledAttributes" } &&
                        mainStackTrace.any {
                            it.className == "android.view.View" && it.methodName == "<init>"
                        } &&
                        mainStackTrace.any { it.className == "android.view.LayoutInflater" } &&
                        mainStackTrace.any {
                            it.className == "androidx.recyclerview.widget.RecyclerView" && it.methodName == "focusSearch"
                        } &&
                        mainStackTrace.any { it.className == "androidx.recyclerview.widget.LinearLayoutManager" }

                    // 14. The main thread is blocked reading a drawable's string-pool
                    //     data from the APK while a view constructor loads an
                    //     (animated) vector drawable during layout inflation — e.g.
                    //     LayoutInflater -> ... -> MaterialCheckBox.<init> ->
                    //     Resources.getDrawable -> AnimatedVectorDrawable.inflate ->
                    //     VectorDrawable.inflate -> VectorDrawable$VFullPath.
                    //     updateStateFromTypedArray -> TypedArray.getString ->
                    //     AssetManager.getPooledStringForCookie ->
                    //     ApkAssets.getStringFromPool -> StringBlock.getSequence ->
                    //     StringBlock.nativeGetString (top frame, a native resource-
                    //     string read). This is a framework resource decode / cold
                    //     resource-cache cost on a slow or busy device (reported from
                    //     a ZTE Claro TV Box 4k, SDK 34, app 1.7.8) that the app
                    //     cannot act on: the stack has zero UFM frames, and the only
                    //     non-platform frames are the Material view constructor and
                    //     AndroidX layout/fragment machinery. A genuine freeze keeps
                    //     the main thread inside app business logic (an app frame on
                    //     the stack, or a top frame that is not the string-pool read
                    //     under a checkbox constructor + LayoutInflater) and still
                    //     fails this test.
                    val isVectorDrawableStringPoolStall =
                        topFrame?.className == "android.content.res.StringBlock" &&
                        (topFrame?.methodName == "nativeGetString" || topFrame?.methodName == "getSequence") &&
                        mainStackTrace.any {
                            it.className == "com.google.android.material.checkbox.MaterialCheckBox" &&
                                it.methodName == "<init>"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.graphics.drawable.AnimatedVectorDrawable" &&
                                it.methodName == "inflate"
                        } &&
                        mainStackTrace.any {
                            it.className.startsWith("android.graphics.drawable.VectorDrawable") &&
                                it.methodName == "inflate"
                        } &&
                        mainStackTrace.any { it.className == "android.view.LayoutInflater" } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 15. The main thread is building a content:// URI for a
                    //     share/open action through FileProvider when the device
                    //     is slow or busy — e.g. the "Standard share" action
                    //     (performStandardShare) while a TV D-pad OK key event is
                    //     being dispatched: View.performClick -> onClick -> lambda
                    //     -> <helper> -> FileProvider.getUriForFile -> Uri.encode
                    //     (top frame). Building the content URI is a trivially
                    //     fast framework operation — Uri.encode walks the file
                    //     path once (O(path length)) and getUriForFile only looks
                    //     up the cached path strategy, builds a string and parses
                    //     the resulting content URI — so it cannot by itself
                    //     occupy the main thread for 5 s. Even the multi-file
                    //     ACTION_SEND_MULTIPLE worst case is tiny: the parceled
                    //     EXTRA_STREAM URI list hits the ~1 MB binder transaction
                    //     limit at roughly ten thousand files, capping the
                    //     getUriForFile loop at tens of milliseconds even on a
                    //     slow device. The >5 s block is therefore device-side
                    //     slowness / CPU starvation (reported from a ZTE Claro TV
                    //     Box 4k, SDK 34, app 1.7.8) while the app runs its
                    //     standard, fast share code — the app cannot act on it. A
                    //     genuine freeze keeps the main thread inside heavy app
                    //     business logic (the currently executing frame is not
                    //     Uri.encode under a FileProvider call) and still fails
                    //     this test.
                    val isFileProviderUriEncodeStall =
                        topFrame?.className == "android.net.Uri" &&
                        topFrame?.methodName == "encode" &&
                        mainStackTrace.any { it.className == "androidx.core.content.FileProvider" }

                    // 16. The main thread is sampled inside a framework
                    //     SpannableStringBuilder span bookkeeping operation — top
                    //     frame `android.text.SpannableStringBuilder.
                    //     restoreInvariants`/`removeSpan` — while a main-looper
                    //     Runnable is being dispatched: a non-platform `run()` frame
                    //     with `Handler.handleCallback` directly below it (reported
                    //     from a TECNO TECNO KJ5, SDK 33, app 1.7.8-FOSS). Removing a
                    //     single span walks the builder's span array, shifts the
                    //     entries and re-establishes the sorted-order invariant —
                    //     work bounded by the number of spans the app places on the
                    //     text (search highlights are scoped to the currently loaded
                    //     text page; syntax highlighting is capped at the edit-mode
                    //     size limit), so it cannot by itself occupy the main thread
                    //     for 5 s. A later report from the SAME device and session
                    //     sampled the identical span-removal chain one step further:
                    //     the TextView reacting to the removal and invalidating
                    //     itself — top frame `android.view.View.invalidate`, under
                    //     `TextView.spanChange` -> `TextView$ChangeWatcher.
                    //     onSpanRemoved` -> `SpannableStringBuilder.sendSpanRemoved`/
                    //     `removeSpan`, again reached from the same main-looper
                    //     Runnable dispatch. `View.invalidate` only marks the view
                    //     dirty (an O(1) flag set), so the whole chain is the same
                    //     bounded framework bookkeeping as the removeSpan-top shape.
                    //     A later report from the same device and session sampled the
                    //     identical chain one instruction deeper again — top frame
                    //     `java.util.IdentityHashMap.get`, the insertion-order-map
                    //     lookup/update inside `restoreInvariants`' bounded span-order
                    //     walk — the same span-removal operation, just caught at a
                    //     deeper O(1) map call (Shape 3); the latest report samples the
                    //     same operation deeper still, inside the recursive `calcMax`
                    //     max-walk that `restoreInvariants` runs to re-establish the
                    //     span-order invariant — the same bounded bookkeeping, caught
                    //     at the recursion itself (Shape 4).
                    //     The >5 s block is therefore device-side
                    //     slowness / CPU starvation or a post-stall sample of the
                    //     backlog the main looper drains after a genuine stall. A
                    //     genuine freeze that keeps the main thread inside heavy app
                    //     span work reaches the builder from app business logic
                    //     WITHOUT a `Handler.handleCallback` message-dispatch frame on
                    //     the stack (the app calls setSpan/removeSpan directly, e.g.
                    //     from the search-highlight path or adapter bind code, not
                    //     from a Runnable just dispatched by the main Handler) and is
                    //     still reported.
                    val isSpannableSpanRemovalStall =
                        mainStackTrace.withIndex().any { (i, frame) ->
                            frame.methodName == "run" &&
                            PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
                            mainStackTrace.getOrNull(i + 1)?.className == "android.os.Handler" &&
                            mainStackTrace.getOrNull(i + 1)?.methodName == "handleCallback"
                        } &&
                        (
                            // Shape 1 — sampled directly inside the builder's span
                            // bookkeeping: top frame `SpannableStringBuilder.
                            // removeSpan`/`restoreInvariants`.
                            (topFrame?.className == "android.text.SpannableStringBuilder" &&
                             (topFrame?.methodName == "removeSpan" ||
                              topFrame?.methodName == "restoreInvariants")) ||
                            // Shape 2 — sampled one step further along the same
                            // span-removal notification chain: the TextView reacting
                            // to the removal and invalidating itself (top frame
                            // `View.invalidate`), with the framework's change
                            // notification chain (`TextView.spanChange` ->
                            // `TextView$ChangeWatcher.onSpanRemoved` ->
                            // `SpannableStringBuilder.sendSpanRemoved`/`removeSpan`)
                            // present on the stack.
                            (topFrame?.className == "android.view.View" &&
                             topFrame?.methodName == "invalidate" &&
                             mainStackTrace.any {
                                 it.className == "android.widget.TextView" && it.methodName == "spanChange"
                             } &&
                             mainStackTrace.any {
                                 it.className == "android.widget.TextView\$ChangeWatcher" &&
                                     it.methodName == "onSpanRemoved"
                             } &&
                             mainStackTrace.any {
                                 it.className == "android.text.SpannableStringBuilder" &&
                                 (it.methodName == "removeSpan" ||
                                  it.methodName == "restoreInvariants" ||
                                  it.methodName == "sendSpanRemoved")
                             }) ||
                            // Shape 3 — sampled one instruction deeper inside the
                            // same bounded span-removal bookkeeping: `restoreInvariants`
                            // re-establishes the sorted-order invariant by walking the
                            // span array and querying/updating its insertion-order map,
                            // so the sample can catch the `IdentityHashMap.get`/`put`
                            // call inside that walk (top frame) instead of the
                            // `removeSpan`/`restoreInvariants` frame itself (reported
                            // from the same TECNO TECNO KJ5, SDK 33, app 1.7.8-FOSS
                            // device and session). `IdentityHashMap.get`/`put` is an
                            // O(1) map lookup/insert per span in the walk — the whole
                            // walk stays bounded by the span count, so it cannot by
                            // itself occupy the main thread for 5 s.
                            (topFrame?.className == "java.util.IdentityHashMap" &&
                             (topFrame?.methodName == "get" || topFrame?.methodName == "put") &&
                             mainStackTrace.any {
                                 it.className == "android.text.SpannableStringBuilder" &&
                                 it.methodName == "restoreInvariants"
                             } &&
                             mainStackTrace.any {
                                 it.className == "android.text.SpannableStringBuilder" &&
                                 it.methodName == "removeSpan"
                             }) ||
                            // Shape 4 — sampled even deeper inside the same bounded
                            // span-removal bookkeeping: `restoreInvariants` re-establishes
                            // the sorted-order invariant by recursively recomputing each
                            // span bucket's maximum (the `calcMax` recursion over the
                            // fixed bucket tree), so the sample can catch that recursion
                            // (top frame `SpannableStringBuilder.calcMax`) instead of the
                            // `removeSpan`/`restoreInvariants` frame itself or the
                            // `IdentityHashMap.get`/`put` call inside the walk (reported
                            // from the same TECNO TECNO KJ5, SDK 33, app 1.7.8-FOSS device
                            // and session). `calcMax`'s recursion depth is bounded by the
                            // fixed number of span buckets and the total walk stays
                            // bounded by the span count — bounded framework bookkeeping,
                            // so it cannot by itself occupy the main thread for 5 s.
                            (topFrame?.className == "android.text.SpannableStringBuilder" &&
                             topFrame?.methodName == "calcMax" &&
                             mainStackTrace.any {
                                 it.className == "android.text.SpannableStringBuilder" &&
                                 it.methodName == "restoreInvariants"
                             } &&
                             mainStackTrace.any {
                                 it.className == "android.text.SpannableStringBuilder" &&
                                 it.methodName == "removeSpan"
                             })
                        )

                    // 17. The main thread is sampled inside the framework's text-drawing
                    //     path for an editable TextView (EditText) during a normal frame
                    //     draw — top frame `android.graphics.BaseRecordingCanvas.
                    //     nDrawTextRun`/`drawTextRun`, under `android.text.Layout.drawText`
                    //     -> `Editor.drawHardwareAcceleratedInner` -> `Editor.onDraw` ->
                    //     `TextView.onDraw`, dispatched from `Choreographer.doFrame` /
                    //     `ViewRootImpl.performDraw` (reported from a TECNO TECNO KJ5,
                    //     SDK 33, app 1.7.8-FOSS). The draw is bounded to the EditText's
                    //     visible lines (`TextView.onDraw` only draws the line range that
                    //     intersects the viewport), so it cannot by itself occupy the main
                    //     thread for 5 s; the stack has zero UFM frames — the only
                    //     non-platform frame is the AndroidX ConstraintLayout.dispatchDraw
                    //     in the draw chain, which breaks the pure-framework test but is
                    //     still a bundled-library view-layout frame, not app business logic.
                    //     The >5 s block is therefore device-side slowness / CPU starvation,
                    //     or a post-stall sample: the Choreographer frame callback is an
                    //     async message that the main looper can process ahead of the
                    //     overdue sync heartbeat ticker after a stall, leaving
                    //     `tickerJustRan` false while the sampled draw is fast post-stall
                    //     work. A genuine freeze keeps the main thread inside app business
                    //     logic — an app frame (`za.kilowatch.ultimatefilemanager.*`) on
                    //     the stack, or a custom view whose own onDraw performs heavy text
                    //     drawing (its app class frame appears on the stack) — and still
                    //     fails this test.
                    val isTextDrawFrameStall =
                        topFrame?.className == "android.graphics.BaseRecordingCanvas" &&
                        (topFrame?.methodName == "nDrawTextRun" ||
                         topFrame?.methodName == "drawTextRun") &&
                        mainStackTrace.any {
                            it.className == "android.widget.TextView" && it.methodName == "onDraw"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.widget.Editor" &&
                            (it.methodName == "onDraw" ||
                             it.methodName == "drawHardwareAccelerated" ||
                             it.methodName == "drawHardwareAcceleratedInner")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.text.Layout" && it.methodName == "drawText"
                        } &&
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" && it.methodName == "performDraw"
                        }) &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 18. The main thread is sampled inside the framework's native text
                    //     measurement while an EditText processes a character committed by
                    //     the IME — top frame `android.graphics.text.MeasuredText$Builder.
                    //     nBuildMeasuredText`/`build`/`nFreeBuilder` (the native free that
                    //     `build()` runs on the previous builder before measuring the new
                    //     paragraph), under `MeasuredParagraph.
                    //     buildForStaticLayout` -> `StaticLayout.generate` -> `DynamicLayout.
                    //     reflow`/`DynamicLayout$ChangeWatcher.reflow`, reached from the
                    //     IME text-input path (`BaseInputConnection.replaceText` -> the
                    //     editable's `replace` -> `SpannableStringBuilder.replace` ->
                    //     `sendTextChanged` -> the TextView's watcher chain) (reported
                    //     from a TECNO TECNO KJ5, SDK 33, app 1.7.8-FOSS — the same
                    //     device and session that produced the already-filtered
                    //     `nDrawTextRun` and `SpannableStringBuilder.removeSpan` reports,
                    //     and the `nBuildMeasuredText`/`build` sibling sampled one frame
                    //     further inside `MeasuredText$Builder.build()`).
                    //     This is the normal framework text-layout work that runs every
                    //     time the user types into any EditText: the only non-platform
                    //     frames on the stack are the framework's own text-change
                    //     notification chain — the TextView's TextWatcher `onTextChanged`
                    //     callbacks and the emoji-aware editable wrapper (e.g.
                    //     `androidx.emoji2.text.SpannableBuilder`) that the IME edits
                    //     through — not heavy app business logic; the app merely runs its
                    //     standard edit path. The measurement is bounded by the edited
                    //     paragraph, and the Text Viewer/Editor's edit mode is already
                    //     capped at 128 KB (EDIT_MAX_BYTES), so it cannot by itself hold
                    //     the main thread for 5 s on a normally-provisioned device; the
                    //     >5 s block is device-side slowness / CPU starvation on a very
                    //     low-end device. A genuine freeze keeps the main thread inside
                    //     app business logic — the top frame is not the native
                    //     measurement, or the reflow is not reached from an IME text edit
                    //     (no `BaseInputConnection.replaceText` frame, e.g. the app calls
                    //     setText/append directly) — and still fails this test.
                    val isTextMeasurementDuringInputStall =
                        topFrame?.className == "android.graphics.text.MeasuredText\$Builder" &&
                        (topFrame?.methodName == "nBuildMeasuredText" ||
                         topFrame?.methodName == "build" ||
                         topFrame?.methodName == "nFreeBuilder") &&
                        mainStackTrace.any {
                            (it.className == "android.text.DynamicLayout" ||
                             it.className == "android.text.DynamicLayout\$ChangeWatcher") &&
                            it.methodName == "reflow"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.inputmethod.BaseInputConnection" &&
                            it.methodName == "replaceText"
                        }

                    // 19. The main thread is sampled inside WorkManager's
                    //     SystemJobService while the system's JobScheduler starts a
                    //     scheduled job on the main thread — top frame `rr9.hashCode()`
                    //     (the R8-obfuscated WorkManager-internal type used as the
                    //     active-jobs map key), under `HashMap.hash`/`HashMap.put`,
                    //     under `androidx.work.impl.background.systemjob.SystemJobService.
                    //     onStartJob`, dispatched by `JobServiceEngine$JobHandler.
                    //     handleMessage` (reported from a Google Pixel 6a, SDK 37,
                    //     app 1.7.6). JobScheduler delivers job callbacks on the main
                    //     thread; `onStartJob` inserts the fired job into WorkManager's
                    //     active-jobs HashMap, and UFM's own workers (Advanced Sync,
                    //     instant sync, …) run on WorkManager's background executor —
                    //     never inside `onStartJob`. Computing a hash code and
                    //     inserting into a HashMap is O(1) bounded bookkeeping that
                    //     cannot by itself occupy the main thread for 5 s; the >5 s
                    //     block is device-side slowness / CPU starvation (this report's
                    //     `WM.task-1` thread is RUNNABLE, busy in a background
                    //     WorkManager task, consistent with CPU starvation of the main
                    //     thread) or a post-stall sample of the backlog the main looper
                    //     drains after a genuine stall. The stack has zero
                    //     `za.kilowatch.ultimatefilemanager` frames — the current frame
                    //     is WorkManager library bookkeeping the app cannot act on. A
                    //     genuine freeze keeps an app frame on the stack and still fails
                    //     this test.
                    val isSystemJobServiceStartStall =
                        mainStackTrace.any {
                            it.className == "androidx.work.impl.background.systemjob.SystemJobService" &&
                            it.methodName == "onStartJob"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.app.job.JobServiceEngine\$JobHandler" &&
                            it.methodName == "handleMessage"
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        (
                            topFrame?.methodName == "hashCode" ||
                            (topFrame?.className == "java.util.HashMap" &&
                             (topFrame?.methodName == "hash" ||
                              topFrame?.methodName == "put" ||
                              topFrame?.methodName == "putVal"))
                        )

                    // 20. The main thread is sampled at the entry of a freshly
                    //     dispatched main-looper Runnable — top frame `ne2.run`
                    //     (a non-platform, R8-obfuscated `run()` method) sitting
                    //     directly on `android.os.Handler.handleCallback`
                    //     (reported from a TECNO TECNO KJ5, SDK 33, app 1.7.8-FOSS
                    //     — the same device and session that produced the
                    //     already-filtered `MeasuredText`, `nDrawTextRun`,
                    //     `SpannableStringBuilder.removeSpan` and `View.invalidate`
                    //     reports). The sampled Runnable was just entered — its
                    //     `run()` is the TOP frame with `Handler.handleCallback`
                    //     directly below it and no deeper frames, so the main
                    //     looper is demonstrably processing messages at sample
                    //     time, which a thread parked inside a >5 s block cannot
                    //     do. The >5 s block therefore occurred in a PREVIOUS
                    //     main-looper message and this sample is the post-stall
                    //     backlog the looper drains after recovery — the same
                    //     family as the `StringBuilder.<init>`/`append` post-stall
                    //     artifacts (filter 10), just sampled one frame earlier at
                    //     the Runnable's own entry. This differs from the
                    //     watchdog-heartbeat self-sample (`tickerJustRan`, filter
                    //     4): there the watchdog catches ITS OWN 1-second ticker
                    //     with a fresh timestamp; here `ne2` is a different
                    //     main-looper Runnable with a stale timestamp, so
                    //     `tickerJustRan` is false. A genuine freeze keeps the
                    //     main thread inside the blocking work — the top frame is
                    //     NOT a bare `run()` entry directly on
                    //     `Handler.handleCallback` (it is a deeper blocking frame
                    //     such as a lock, file I/O, or binder call) — and is
                    //     still reported.
                    val isBareRunTopPostStallStall =
                        topFrame?.methodName == "run" &&
                        PLATFORM_PREFIXES.none { topFrame.className.startsWith(it) } &&
                        mainStackTrace.getOrNull(1)?.className == "android.os.Handler" &&
                        mainStackTrace.getOrNull(1)?.methodName == "handleCallback" &&
                        // Exclude the watchdog-heartbeat re-post shape (which
                        // carries a Handler.postDelayed frame and is already
                        // handled by `tickerJustRan`).
                        mainStackTrace.none {
                            it.className == "android.os.Handler" && it.methodName == "postDelayed"
                        }

                    // 21. The main thread is sampled inside a device-vendor (OEM)
                    //     HubSDK system-service lookup that the vendor ROM injects
                    //     into the frame-rendering pipeline — e.g. TECNO/Transsion's
                    //     `com.transsion.hubcore.view.TranChoreographerImpl.
                    //     skippedFrames` (a Choreographer hook the ROM installs in
                    //     every app's frame loop) -> `com.transsion.hubsdk.
                    //     trancare.trancareassist.TranTrancareAssistManager.getService`
                    //     -> `com.transsion.hubsdk.TranServiceManager.getServiceIBinder`
                    //     -> `android.os.ServiceManager.getService` ->
                    //     `IServiceManager$Stub$Proxy.checkService` ->
                    //     `BinderProxy.transact` -> `transactNative` (top frame),
                    //     reported from a TECNO TECNO KL7, SDK 34, app 1.7.8-GOOGLE.
                    //     The main thread is inside `Choreographer.doFrame`, and the
                    //     vendor's skipped-frame handler performs a synchronous
                    //     binder round-trip to the system server's ServiceManager to
                    //     fetch its own system service. The >5 s block is the system
                    //     server's response latency to that vendor-initiated lookup,
                    //     which the app cannot act on — the stack has zero UFM
                    //     frames, and the vendor SDK's class names (`com.transsion.*`,
                    //     injected by the TECNO ROM, not part of this app) are not
                    //     platform-prefixed, so `isPureFrameworkStack` is false even
                    //     though the wait is the same system-side class. A genuine
                    //     freeze keeps the main thread inside app business logic (an
                    //     app frame on the stack, or a top frame that is not
                    //     `BinderProxy.transact`/`transactNative`) and still fails
                    //     this test.
                    val isVendorSdkServiceLookupStall =
                        topFrame?.className == "android.os.BinderProxy" &&
                        (topFrame?.methodName == "transact" || topFrame?.methodName == "transactNative") &&
                        mainStackTrace.any {
                            it.className.startsWith("com.transsion.hubsdk") ||
                            it.className.startsWith("com.transsion.hubcore")
                        } &&
                        mainStackTrace.any {
                            it.className.startsWith("android.os.ServiceManager") ||
                            (it.className == "android.os.IServiceManager\$Stub\$Proxy" &&
                             (it.methodName == "checkService" || it.methodName == "getService"))
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 22. The main thread is sampled inside a recursive deep-equals /
                    //     object-graph comparison while a main-looper Runnable is being
                    //     dispatched — top frame `kh2.equals` (an R8-obfuscated `equals`
                    //     on an app/library model class), under `b94.d` -> `uf1.equals`
                    //     -> `b94.d` -> `iq9.c` -> `jp3.c` -> `aa.run` sitting directly
                    //     on `android.os.Handler.handleCallback` (reported from a Google
                    //     Google TV Streamer, SDK 34, app 1.7.6-GOOGLE — the same device
                    //     and session that produced the already-filtered
                    //     `StringBuilder.<init>`/`append` post-stall report from the same
                    //     `aa.run` Runnable, filter 10). The app or a bundled library is
                    //     comparing two object graphs element-by-element: two non-platform
                    //     `equals` frames with a shared compare helper (`b94.d`) invoked
                    //     between them prove a nested value comparison, and every frame
                    //     strictly above the Runnable's `run()` is obfuscated non-platform
                    //     code — no lock, file I/O, network, or binder frame anywhere on
                    //     the stack — so the sampled work is pure CPU-bound model equality
                    //     that cannot by itself hold the main thread for 5 s at realistic
                    //     data sizes. The >5 s block is device-side CPU starvation (this
                    //     report's `DlnaFetchThread`, `DlnaSsdpListener` and
                    //     `DefaultDispatcher-worker-*` threads are all RUNNABLE, busy with
                    //     SSDP/DLNA discovery and content-provider queries, starving the
                    //     main thread) or a post-stall sample of the backlog the main
                    //     looper drains after a genuine stall — the same `aa.run` family
                    //     already classified as post-stall in filter 10. A genuine freeze
                    //     keeps the main thread inside blocking work — a
                    //     lock/`wait`/`park`, a `BinderProxy.transact`, a file or network
                    //     I/O frame, or a top frame that is not an `equals` in a
                    //     comparison chain — and is still reported. Comparison work
                    //     reached from app business logic WITHOUT a
                    //     `Handler.handleCallback`-dispatched `run()` frame (e.g. an
                    //     adapter's bind code calling equals directly) is also still
                    //     reported.
                    val isDeepEqualsChainStall =
                        run {
                            val runIndex = mainStackTrace.withIndex().firstOrNull { (i, frame) ->
                                frame.methodName == "run" &&
                                PLATFORM_PREFIXES.none { p -> frame.className.startsWith(p) } &&
                                mainStackTrace.getOrNull(i + 1)?.className == "android.os.Handler" &&
                                mainStackTrace.getOrNull(i + 1)?.methodName == "handleCallback"
                            }?.index
                            runIndex != null && runIndex > 0 &&
                            topFrame?.methodName == "equals" &&
                            PLATFORM_PREFIXES.none { p -> topFrame.className.startsWith(p) } &&
                            // the comparison is recursive — at least one more non-platform
                            // `equals` deeper in the chain, reached through the same
                            // Runnable's call path
                            mainStackTrace.drop(1).any { frame ->
                                frame.methodName == "equals" &&
                                PLATFORM_PREFIXES.none { p -> frame.className.startsWith(p) }
                            } &&
                            // every frame strictly above the Runnable's `run()` is
                            // obfuscated non-platform code — the sampled work is the
                            // app/library's own comparison chain, no framework frame
                            // executing above the dispatch
                            mainStackTrace.take(runIndex).all { frame ->
                                PLATFORM_PREFIXES.none { p -> frame.className.startsWith(p) }
                            } &&
                            // no framework blocking primitive anywhere on the stack —
                            // a genuine freeze parks the main thread in one of these
                            // instead of in a CPU-bound equals chain
                            mainStackTrace.none { frame ->
                                (frame.className == "android.os.BinderProxy" &&
                                 (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                                (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                                frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                                frame.className.startsWith("java.io.") ||
                                frame.className.startsWith("libcore.io.")
                            }
                        }

                    // 23. The main thread is blocked on a synchronous binder call to
                    //     the system server's ActivityTaskManager (Android 10+, API 29+)
                    //     or ActivityManager (Android 9 and below, API <= 28) while the
                    //     app launches an Activity — e.g. LanguageWelcomeActivity.onCreate
                    //     or a button onClick handler -> Activity.startActivity ->
                    //     startActivityForResult -> Instrumentation.execStartActivity ->
                    //     IActivityTaskManager$Stub$Proxy.startActivity /
                    //     IActivityManager$Stub$Proxy.startActivity ->
                    //     BinderProxy.transact -> transactNative (top frame) (reported
                    //     from a Xiaomi MiTV-AFMU0, SDK 34, app 1.8.0-GOOGLE, and a
                    //     Droidlogic r34ay, SDK 28, app 2.0.9-GOOGLE). The app merely
                    //     invoked the one-line framework API `startActivity()`; the >5 s
                    //     block is the system server's response latency to the
                    //     activity-launch transaction, which the app cannot act on. The
                    //     top frame is the binder transact into the system server — the
                    //     app is inside the round-trip, not executing business logic —
                    //     so even though the stack carries the launching Activity's own
                    //     `onCreate` or click handler call-path frame, the wait is still
                    //     system-side, the same class as the unbindService binder filter
                    //     above. A genuine freeze that runs app business logic has an app
                    //     frame as the current frame (the top frame is not
                    //     `BinderProxy.transact`/`transactNative`) and is still reported.
                    val isActivityLaunchBinderStall = isActivityLaunchBinderStall(topFrame, mainStackTrace)

                    // 24. The main thread is sampled inside a trivial view lookup
                    //     while an Activity's own `onCreate` runs during a
                    //     framework-driven cold-start Activity launch — e.g. the UFM
                    //     SAF document picker `SafPickerActivity.onCreate` ->
                    //     `setupViews()` -> `<obfuscated helper>.findViewById` (top
                    //     frame), under `Activity.performCreate` ->
                    //     `Instrumentation.callActivityOnCreate` ->
                    //     `ActivityThread.performLaunchActivity` (reported from an
                    //     onn onn. Streaming Device 4K pro, SDK 34, app 1.7.7). The
                    //     stack has exactly ONE app frame — the Activity's own
                    //     `onCreate` lifecycle callback that the framework invoked —
                    //     and the currently executing frame is `findViewById`, an
                    //     O(view-tree depth) lookup that cannot by itself occupy the
                    //     main thread for 5 s; the app's `onCreate` merely inflates
                    //     its content view and resolves a handful of view references
                    //     before its (bounded, in-memory) list build. The >5 s block
                    //     is therefore the framework-driven launch itself — cold-start
                    //     class loading, layout inflation and resource decode on a
                    //     low-end device, with the report's own background threads
                    //     (SSDP/DLNA discovery, SQLite, Netty event loops) RUNNABLE
                    //     and starving the main thread — which the app cannot act on,
                    //     the same class as the Activity-onStart and MaterialButton-
                    //     inflation filters above. A genuine freeze keeps the main
                    //     thread inside app business logic — a top frame that is not
                    //     `findViewById`, more than one app frame, or the Activity's
                    //     `onCreate` itself executing the blocking work (its frame is
                    //     the current/top frame, or it calls directly into a lock,
                    //     I/O, or binder) — and is still reported.
                    val isActivityOnCreateViewLookupStall =
                        topFrame?.methodName == "findViewById" &&
                        mainStackTrace.any {
                            (it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnCreate") ||
                            (it.className == "android.app.Activity" && it.methodName == "performCreate")
                        } &&
                        mainStackTrace.count { it.className.startsWith(APP_PACKAGE) } == 1 &&
                        run {
                            val appIdx = mainStackTrace.indexOfFirst { it.className.startsWith(APP_PACKAGE) }
                            appIdx > 0 &&
                            appIdx < mainStackTrace.lastIndex &&
                            mainStackTrace[appIdx].className.endsWith("Activity") &&
                            mainStackTrace[appIdx].methodName == "onCreate"
                        }

                    // 25. The main thread is sampled inside the framework's
                    //     text-measurement span query while an editable TextView
                    //     measures itself during a normal frame — the currently
                    //     executing frame is one of `android.text.SpannableStringBuilder.sort`
                    //     (the span-index sort that `getSpans` runs after collecting
                    //     a line's spans), `SpannableStringBuilder.getSpansRec` (the
                    //     bounded recursive collection itself, sampled one or more
                    //     frames earlier inside the same `getSpans` call), or
                    //     `SpannableStringBuilder.getSpans` (the entry point) —
                    //     reached via `SpannableStringBuilder.getSpans` -> the
                    //     emoji-aware spanned wrapper's `getSpans` (an R8-obfuscated
                    //     bundled-library frame, e.g. `androidx.emoji2.text.
                    //     SpannableBuilder`, that delegates span queries to the inner
                    //     builder) -> `SpanSet.init` -> the `TextLine` measure chain
                    //     (`handleRun`/`measureRun`/`measure`/`metrics`) ->
                    //     `Layout.getLineMax`/`getLineExtent` ->
                    //     `TextView.desired`/`onMeasure`, dispatched from a
                    //     frame-draw measure pass (`Choreographer.doFrame` /
                    //     `ViewRootImpl.performMeasure`/`performTraversals`)
                    //     (reported from a TECNO TECNO KJ5, SDK 33, app 1.7.8-FOSS —
                    //     the same device and session that produced the already-
                    //     filtered `nDrawTextRun`, `MeasuredText`,
                    //     `SpannableStringBuilder.removeSpan`, `IdentityHashMap.get`
                    //     and `View.invalidate` reports). The `getSpansRec`-top shape
                    //     was reported from the same TECNO TECNO KJ5, SDK 33, app
                    //     1.7.8-FOSS device and session, sampled one instruction
                    //     deeper inside the same `getSpans` call — `getSpansRec`'s
                    //     recursion depth is bounded by the fixed number of span
                    //     buckets and the whole collection is bounded by the queried
                    //     line's span count, so it cannot by itself occupy the main
                    //     thread for 5 s. This is the MEASURE-path
                    //     counterpart of the filtered nDrawTextRun draw path: the
                    //     framework's own line measurement queries the line's spans
                    //     via `SpanSet.init`, and `getSpans` sorts the collected span
                    //     indices — work bounded by the number of spans the app
                    //     places on the text (search highlights are scoped to the
                    //     currently loaded text page; syntax highlighting is capped
                    //     at the edit-mode size limit), so it cannot by itself occupy
                    //     the main thread for 5 s. The stack has zero
                    //     `za.kilowatch.ultimatefilemanager` frames — the only
                    //     non-platform frame is the bundled-library spanned wrapper's
                    //     `getSpans`, not app business logic. The >5 s block is
                    //     therefore device-side slowness / CPU starvation on a very
                    //     low-end device, or a post-stall sample (the Choreographer
                    //     frame callback is an async message the main looper can
                    //     process ahead of the overdue sync heartbeat ticker after a
                    //     stall, leaving `tickerJustRan` false while the sampled
                    //     measure is fast post-stall work). A genuine freeze keeps
                    //     the main thread inside app business logic or heavy app
                    //     span work — an app frame on the stack, or a span query
                    //     that is not reached from the framework's
                    //     `SpanSet.init`/`TextLine`/`TextView.onMeasure` measure
                    //     path — and still fails this test.
                    val isTextMeasureSpanQueryStall =
                        topFrame?.className == "android.text.SpannableStringBuilder" &&
                        (topFrame?.methodName == "sort" ||
                         topFrame?.methodName == "getSpansRec" ||
                         topFrame?.methodName == "getSpans") &&
                        mainStackTrace.any {
                            it.className == "android.text.SpannableStringBuilder" &&
                            it.methodName == "getSpans"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.text.SpanSet" && it.methodName == "init"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.text.TextLine" &&
                            (it.methodName == "handleRun" ||
                             it.methodName == "measureRun" ||
                             it.methodName == "measure" ||
                             it.methodName == "metrics")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.widget.TextView" &&
                            (it.methodName == "onMeasure" || it.methodName == "desired")
                        } &&
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performMeasure" || it.methodName == "performTraversals")
                        }) &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 26. The main thread is sampled inside the super-constructor chain
                    //     of an Activity while the framework cold-starts that Activity —
                    //     e.g. ActivityThread.performLaunchActivity ->
                    //     Instrumentation.newActivity -> Class.newInstance ->
                    //     LanguageWelcomeActivity.<init> -> AppCompatActivity.<init> ->
                    //     FragmentActivity.<init> -> ComponentActivity.<init> ->
                    //     <obfuscated lifecycle helper>.a -> <obfuscated lifecycle
                    //     owner>.getLifecycle (top frame, a trivial field-returning
                    //     getter) (reported from a SEI Robotics Movix Pro, SDK 28,
                    //     app 1.8.0-GOOGLE). The currently executing frame is
                    //     `getLifecycle()`, which just returns the lifecycle-owner's
                    //     registry field and cannot by itself occupy the main thread
                    //     for 5 s; the only app frame is the launching Activity's own
                    //     `<init>` (its constructor body has not even run — `super()`
                    //     is still in progress), so the >5 s block is the one-time
                    //     framework-driven cold-start cost (class loading, resource
                    //     decode) on a low-end device, which the app cannot act on.
                    //     The `AnrWatchdogThread` now treats a main-thread stack whose
                    //     top frame is `getLifecycle`, with a `Class.newInstance`
                    //     frame and a framework Activity-launch frame
                    //     (`AppComponentFactory.instantiateActivity`/
                    //     `Instrumentation.newActivity`/`ActivityThread.
                    //     performLaunchActivity`), where every app frame is an Activity
                    //     `<init>` constructor, as a false positive and resets its
                    //     heartbeat instead of writing a report. Genuine freezes keep
                    //     the main thread inside app business logic — the top frame is
                    //     not `getLifecycle`, or the Activity's own constructor (or a
                    //     helper it constructs) is executing blocking work — and are
                    //     still reported.
                    val isActivityConstructorLifecycleStall =
                        topFrame?.methodName == "getLifecycle" &&
                        mainStackTrace.any {
                            it.className == "java.lang.Class" && it.methodName == "newInstance"
                        } &&
                        (mainStackTrace.any {
                            it.className == "android.app.AppComponentFactory" && it.methodName == "instantiateActivity"
                        } || mainStackTrace.any {
                            it.className == "android.app.Instrumentation" && it.methodName == "newActivity"
                        } || mainStackTrace.any {
                            it.className == "android.app.ActivityThread" && it.methodName == "performLaunchActivity"
                        }) &&
                        mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.let { appFrames ->
                            appFrames.isNotEmpty() &&
                                appFrames.all { it.methodName == "<init>" && it.className.endsWith("Activity") }
                        }

                    // 27. The main thread is sampled inside the `Thread` constructor
                    //     bookkeeping while a bundled Google Play module (here the
                    //     Measurement / Firebase Analytics dynamite module,
                    //     `com.google.android.gms.dynamite_measurementdynamite`, whose
                    //     classes are R8-obfuscated to short names such as `m7.*` inside
                    //     the dynamically loaded module) creates a Thread from a
                    //     main-looper Runnable — e.g. `Handler.handleCallback` ->
                    //     `m7.lr.run` -> `m7.sh.e` -> `m7.sh.i` -> `m7.sg.<init>` ->
                    //     `Thread.<init>` (constructor chaining) -> `Thread.getThreadGroup`
                    //     -> `Thread.getState` -> `Thread.nativeGetStatus` (top frame) —
                    //     reported from an SDMC HAKO Pro, SDK 34, app 1.7.6-GOOGLE.
                    //     Constructing a Thread is bounded, allocation-only work:
                    //     `getThreadGroup` resolves the creating thread's group,
                    //     `getState`/`nativeGetStatus` read the new thread's status field,
                    //     and no lock, file/network I/O, or binder frame appears anywhere
                    //     on the stack — so the currently executing frame
                    //     (`Thread.nativeGetStatus`) cannot by itself occupy the main
                    //     thread for 5 s. The stack has zero
                    //     `za.kilowatch.ultimatefilemanager` frames: the Thread is being
                    //     created by a bundled-library / Google Play module class
                    //     constructor — the frame directly below the deepest `Thread.<init>`
                    //     is a non-platform `<init>` — not by app business logic, so the
                    //     app cannot act on it. The `AnrWatchdogThread` now treats a
                    //     main-thread stack whose top frame is `Thread.nativeGetStatus`/
                    //     `Thread.getState`/`Thread.getThreadGroup`/`Thread.<init>`, with a
                    //     `Thread.<init>` frame whose direct caller is a non-platform `<init>`
                    //     constructor, and no app frames, as a post-stall sampling artifact /
                    //     device-side slowness and resets its heartbeat instead of writing
                    //     a report. Genuine freezes keep the main thread inside blocking
                    //     work — the top frame is NOT Thread-construction bookkeeping (it is
                    //     a lock, file/network I/O, or binder frame), or an app frame appears
                    //     on the stack (app code creating the Thread) — and are still
                    //     reported.
                    val isLibraryThreadConstructionStall =
                        topFrame?.className == "java.lang.Thread" &&
                        (topFrame?.methodName == "nativeGetStatus" ||
                         topFrame?.methodName == "getState" ||
                         topFrame?.methodName == "getThreadGroup" ||
                         topFrame?.methodName == "<init>") &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        mainStackTrace.withIndex().any { (i, frame) ->
                            frame.className == "java.lang.Thread" && frame.methodName == "<init>" &&
                            mainStackTrace.getOrNull(i + 1)?.let { caller ->
                                caller.methodName == "<init>" &&
                                PLATFORM_PREFIXES.none { caller.className.startsWith(it) }
                            } == true
                        }

                    // 28. The main thread is sampled inside the frame-skip logging
                    //     that a device-vendor (OEM) ROM injects into the
                    //     frame-rendering pipeline — e.g. TECNO/Transsion's
                    //     `com.transsion.hubcore.view.TranChoreographerImpl.
                    //     skippedFrames` (the same Choreographer hook as filter 21,
                    //     but its pure frame-skip LOGGING variant instead of the
                    //     binder service-lookup variant) -> `android.util.Slog.e`
                    //     -> `android.util.Log.println_native` (top frame), under
                    //     `android.view.Choreographer.doFrame` ->
                    //     `Choreographer$FrameDisplayEventReceiver.run` (a vsync
                    //     frame callback freshly dispatched to the main looper by
                    //     `Handler.handleCallback`) (reported from a TECNO TECNO
                    //     KJ5, SDK 33, app 1.7.8-FOSS — the same device and
                    //     session family that produced the already-filtered
                    //     `ne2.run`, `SpannableStringBuilder.*`, `MeasuredText`/
                    //     `nDrawTextRun` and `View.invalidate` reports). The
                    //     sampled frame is the vendor hook emitting the platform's
                    //     standard "Skipped N frames" warning: `Log.println_native`/
                    //     `Slog.e` is a fast log-buffer write (µs-scale) that
                    //     cannot by itself occupy the main thread for 5 s, and a
                    //     thread genuinely parked inside a >5 s block cannot be
                    //     processing a freshly dispatched vsync frame callback at
                    //     sample time — so the >5 s block occurred in a PREVIOUS
                    //     main-looper message and this sample is the post-stall
                    //     first frame after recovery, the same family as filters
                    //     10/20/21/22. The stack has zero
                    //     `za.kilowatch.ultimatefilemanager` frames, and the
                    //     vendor hook's class names (`com.transsion.*`, injected
                    //     by the TECNO ROM, not part of this app) are not
                    //     platform-prefixed, so `isPureFrameworkStack` is false
                    //     even though the wait is the same system-side class. A
                    //     genuine freeze keeps the main thread inside app business
                    //     logic — an app frame on the stack, or a top frame that
                    //     is not a Log/Slog emission under the vendor's
                    //     `skippedFrames` (e.g. a lock, file I/O, or binder
                    //     frame) — and is still reported.
                    val isVendorFrameSkipLoggingStall =
                        (
                            (topFrame?.className == "android.util.Log" &&
                                (topFrame?.methodName == "println_native" ||
                                 topFrame?.methodName == "println")) ||
                            (topFrame?.className == "android.util.Slog" && topFrame?.methodName == "e")
                        ) &&
                        mainStackTrace.any {
                            it.className == "com.transsion.hubcore.view.TranChoreographerImpl" &&
                            it.methodName == "skippedFrames"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.os.Handler" && it.methodName == "handleCallback"
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 29. The main thread is sampled while the framework dispatches the
                    //     Activity-resumed lifecycle event to the Application's registered
                    //     ActivityLifecycleCallbacks during a normal Activity resume — top
                    //     frame `<obfuscated callback>.onActivityResumed` (the R8-obfuscated
                    //     Application-level lifecycle callback UFM registers in UfmApplication
                    //     to apply the saved locale / font size / AMOLED background), invoked
                    //     by `Application.dispatchActivityResumed` ->
                    //     `Activity.dispatchActivityResumed` -> `Activity.onResume` ->
                    //     `<activity>.onResume` -> `Instrumentation.callActivityOnResume` ->
                    //     `Activity.performResume` -> `ActivityThread.performResumeActivity`
                    //     (reported from a TCL BeyondTV, SDK 30, app 1.8.0-GOOGLE). The
                    //     callback body is fast — cached LocaleHelper/FontSizeHelper reads
                    //     (the prefs-lock-contention fix already cached both on main),
                    //     config comparisons and a view lookup, with a conditional
                    //     `activity.recreate()` — and the sample caught the callback at its
                    //     ENTRY: `onActivityResumed` is the TOP frame with no deeper frame
                    //     into the callback body (no `SharedPreferencesImpl`, `findViewById`
                    //     or `recreate` frame), so the main looper had just dispatched the
                    //     ResumeActivityItem and walked the fast resume chain. A thread in
                    //     the middle of that bounded framework dispatch cannot have been
                    //     parked inside a >5 s block in THIS frame — the >5 s block is
                    //     device-side slowness / CPU starvation on a low-end TV (this
                    //     report's `DlnaFetchThread`, `DlnaSsdpListener`,
                    //     `DefaultDispatcher-worker-*`, `NanoHttpd Main Listener` and
                    //     `pool-2-thread-1` are all RUNNABLE, busy with SSDP/DLNA discovery
                    //     and the HTTP streaming server, starving the main thread) or a
                    //     post-stall sample of the backlog the main looper drains after a
                    //     genuine stall. A genuine freeze keeps the main thread inside
                    //     blocking work — the top frame is NOT `onActivityResumed` (it is a
                    //     deeper frame such as a lock, file I/O, binder call, or the
                    //     callback's own body executing blocking work, e.g. an uncached
                    //     `getSharedPreferences` read that appears as a
                    //     `SharedPreferencesImpl` frame) — and is still reported.
                    val isActivityResumedLifecycleDispatchStall =
                        (topFrame?.methodName == "onActivityResumed" || topFrame?.methodName == "onActivityStarted") &&
                        PLATFORM_PREFIXES.none { topFrame.className.startsWith(it) } &&
                        mainStackTrace.any {
                            it.className == "android.app.Application" &&
                            (it.methodName == "dispatchActivityResumed" || it.methodName == "dispatchActivityStarted")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.app.Activity" &&
                            (it.methodName == "dispatchActivityResumed" || it.methodName == "dispatchActivityStarted")
                        }

                    // 30. The main thread is sampled while the framework dispatches the
                    //     Activity-resumed lifecycle event through an Activity's own
                    //     `onPostResume` hook during a normal Activity resume — top frame
                    //     `android.app.Activity.onPostResume` (the platform's empty post-resume
                    //     hook), reached from a non-platform (R8-obfuscated app/library) frame
                    //     — the app Activity's `onPostResume` override calling super — under
                    //     `android.app.Activity.performResume` -> `ActivityThread.
                    //     performResumeActivity` -> `handleResumeActivity` ->
                    //     `servertransaction.ResumeActivityItem.execute` (reported from a
                    //     CADENA CADENA PRO W2 CSB-243, SDK 30, app 1.8.1-FOSS). The currently
                    //     executing frame is the framework's empty `onPostResume` hook, which
                    //     cannot by itself occupy the main thread for 5 s; the sample caught
                    //     the app Activity's `onPostResume` override inside its `super()` call,
                    //     before any of the app's own post-super work could run — so the >5 s
                    //     block is device-side slowness / CPU starvation on a low-end device
                    //     (this report's `ufm-startup-io` is RUNNABLE doing MediaStore
                    //     class-init and `ufm-pairing-init` is WAITING on a keystore lookup,
                    //     while the watchdog's own `ufm-anr-watchdog` sampling thread is
                    //     RUNNABLE) or a post-stall sample of the backlog the main looper
                    //     drains after a genuine stall. A genuine freeze keeps the main thread
                    //     inside blocking work — the top frame is NOT
                    //     `android.app.Activity.onPostResume` (it is a deeper frame such as a
                    //     lock, file I/O, binder call, or the Activity's own post-super work
                    //     executing after `super.onPostResume()` returned) — and is still
                    //     reported.
                    val isActivityPostResumeLifecycleDispatchStall =
                        topFrame?.className == "android.app.Activity" &&
                        topFrame?.methodName == "onPostResume" &&
                        mainStackTrace.getOrNull(1)?.let {
                            PLATFORM_PREFIXES.none { prefix -> it.className.startsWith(prefix) }
                        } == true &&
                        mainStackTrace.any {
                            it.className == "android.app.Activity" && it.methodName == "performResume"
                        }

                    // 31. The main thread is sampled inside the main Handler's
                    //     message-enqueue bookkeeping while a freshly dispatched
                    //     main-looper Runnable schedules a delayed message. The
                    //     sample can catch the enqueue at three points of the same
                    //     `postDelayed` call:
                    //       (a) the entry of the call — top frame
                    //           `android.os.Message.obtain` (the Message-pool
                    //           allocation `Handler.getPostMessage` performs to wrap
                    //           the Runnable) under `android.os.Handler.getPostMessage`
                    //           under `Handler.postDelayed`/`sendMessageDelayed`
                    //           (reported from a Google Pixel 6a, SDK 37, app
                    //           1.8.1-GOOGLE); or
                    //       (b) the deeper enqueue bookkeeping — top frame
                    //           `java.lang.ThreadLocal.get` (an O(1) ThreadLocalMap
                    //           lookup) under `android.os.ThreadLocalWorkSource.getUid`
                    //           under `android.os.Handler.enqueueMessage`, reached
                    //           from `Handler.postDelayed`/`sendMessageDelayed`
                    //           (reported from a Samsung SM-F966U, SDK 36, app
                    //           1.8.0-GOOGLE); or
                    //       (c) the very entry of the call itself — the sample caught
                    //           the Runnable's first `postDelayed` before it
                    //           descended into `getPostMessage`/`Message.obtain`, so
                    //           `Handler.postDelayed`/`sendMessageDelayed` IS the top
                    //           frame, directly under a non-platform `run()` sitting
                    //           on `Handler.handleCallback` (reported from a Google
                    //           Pixel 6a, SDK 37, app 1.7.7-GOOGLE).
                    //     In all three shapes the caller of the postDelayed is a
                    //     non-platform `run()` sitting directly on
                    //     `android.os.Handler.handleCallback`: the sampled Runnable
                    //     was just entered and its `run()` is calling `postDelayed`
                    //     as its first action — the enqueue bookkeeping
                    //     (`Message.obtain`/`getPostMessage`/`getUid`/`ThreadLocal.get`)
                    //     is µs-scale and the `run()` demonstrably has
                    //     `Handler.handleCallback` directly below it, so the main
                    //     looper is processing messages at sample time, which a thread
                    //     parked inside a >5 s block cannot do. The >5 s block
                    //     therefore occurred in a PREVIOUS main-looper message and
                    //     this sample is the post-stall backlog the looper drains
                    //     after recovery — the same family as filters 10 and 20, one
                    //     frame further into the Runnable's entry. This is NOT the
                    //     watchdog's own heartbeat ticker re-post (which
                    //     `tickerJustRan` already handles): the ticker updates
                    //     `lastTickTimestamp` before calling `postDelayed`, so a
                    //     sample inside its re-post would carry a fresh timestamp and
                    //     be suppressed; this report's timestamp was stale, so the
                    //     Runnable is a different post-stall backlog entry. A genuine
                    //     freeze keeps the main thread inside blocking work — the top
                    //     frame is NOT the enqueue bookkeeping (it is a lock, file
                    //     I/O, or binder frame) — and is still reported.
                    val isPostDelayedFromFreshRunStall =
                        // Either the entry of the postDelayed call (Message.obtain /
                        // getPostMessage under Handler.postDelayed) ...
                        ((topFrame?.className == "android.os.Message" &&
                            topFrame?.methodName == "obtain" &&
                            mainStackTrace.getOrNull(1)?.className == "android.os.Handler" &&
                            mainStackTrace.getOrNull(1)?.methodName == "getPostMessage" &&
                            mainStackTrace.getOrNull(2)?.className == "android.os.Handler" &&
                            (mainStackTrace.getOrNull(2)?.methodName == "postDelayed" ||
                             mainStackTrace.getOrNull(2)?.methodName == "sendMessageDelayed")) ||
                         // ... or the deeper enqueue bookkeeping (ThreadLocal.get /
                         // ThreadLocalWorkSource.getUid under Handler.enqueueMessage).
                         (topFrame?.className == "java.lang.ThreadLocal" &&
                            topFrame?.methodName == "get" &&
                            mainStackTrace.getOrNull(1)?.className == "android.os.ThreadLocalWorkSource" &&
                            mainStackTrace.getOrNull(1)?.methodName == "getUid" &&
                            mainStackTrace.getOrNull(2)?.className == "android.os.Handler" &&
                            mainStackTrace.getOrNull(2)?.methodName == "enqueueMessage") ||
                         // ... or the very entry of the call itself — top frame
                         // Handler.postDelayed/sendMessageDelayed (the sample caught
                         // the Runnable's first postDelayed before it descended into
                         // getPostMessage/Message.obtain), directly under a
                         // non-platform run() sitting on Handler.handleCallback.
                         (topFrame?.className == "android.os.Handler" &&
                            (topFrame?.methodName == "postDelayed" || topFrame?.methodName == "sendMessageDelayed") &&
                            mainStackTrace.getOrNull(1)?.methodName == "run" &&
                            mainStackTrace.getOrNull(1)?.let {
                                PLATFORM_PREFIXES.none { prefix -> it.className.startsWith(prefix) }
                            } == true &&
                            mainStackTrace.getOrNull(2)?.className == "android.os.Handler" &&
                            mainStackTrace.getOrNull(2)?.methodName == "handleCallback")) &&
                        mainStackTrace.withIndex().any { (i, frame) ->
                            frame.className == "android.os.Handler" &&
                            (frame.methodName == "postDelayed" || frame.methodName == "sendMessageDelayed") &&
                            mainStackTrace.getOrNull(i + 1)?.methodName == "run" &&
                            mainStackTrace.getOrNull(i + 1)?.let {
                                PLATFORM_PREFIXES.none { prefix -> it.className.startsWith(prefix) }
                            } == true &&
                            mainStackTrace.getOrNull(i + 2)?.className == "android.os.Handler" &&
                            mainStackTrace.getOrNull(i + 2)?.methodName == "handleCallback"
                        }

                    // 32. The main thread is sampled inside a device-vendor ROM's
                    //     Looper-observer hook at the very start of a message dispatch,
                    //     while the hook posts a delayed message back onto the main
                    //     looper — e.g. top frame `android.os.MessageQueue.nativeWake`
                    //     (the µs-scale native wake the looper performs after a message
                    //     is enqueued) under `android.os.MessageQueue.enqueueMessage` ->
                    //     `android.os.Handler.enqueueMessage` ->
                    //     `android.os.Handler.sendMessageAtTime` ->
                    //     `android.os.Handler.sendMessageDelayed` ->
                    //     `android.os.Handler.post`, whose caller is
                    //     `tcl.resource.LooperMonitor.getKernelInfo` invoked by
                    //     `tcl.resource.LooperMonitor.onDispatchStart`, called directly
                    //     by `android.os.Looper.loop` (reported from a TCL BeyondTV,
                    //     SDK 30, app 1.8.1-GOOGLE). TCL's ROM injects `LooperMonitor`
                    //     into the platform Looper so `onDispatchStart` runs at the
                    //     START of every message dispatch; the sample caught the hook's
                    //     `getKernelInfo` posting a delayed message, which is µs-scale
                    //     bookkeeping. `nativeWake`/`enqueueMessage`/`post` cannot by
                    //     themselves occupy the main thread for 5 s, and the main
                    //     thread is demonstrably inside `Looper.loop` dispatching a
                    //     fresh message at sample time — a thread parked inside a
                    //     >5 s block cannot be at the entry of a message dispatch — so
                    //     the >5 s block is device-side slowness / CPU starvation on a
                    //     low-end TV (this report's `DefaultDispatcher-worker-1` is
                    //     RUNNABLE in a socket recv, `NanoHttpd Main Listener` and
                    //     `pool-2-thread-1` are RUNNABLE in accept, and
                    //     `DlnaSsdpListener` is RUNNABLE in recvfrom, busy with DLNA
                    //     discovery and the HTTP streaming server, starving the main
                    //     thread) or a post-stall sample of the backlog the looper
                    //     drains after a genuine stall. The stack has zero
                    //     `za.kilowatch.ultimatefilemanager` frames, and the vendor
                    //     hook's class name (`tcl.resource.LooperMonitor`, injected by
                    //     the TCL ROM, not part of this app) is not platform-prefixed
                    //     so the pure-framework filter did not match. The
                    //     `AnrWatchdogThread` now treats a main-thread stack whose top
                    //     frame is `MessageQueue.nativeWake` under the Handler
                    //     message-enqueue chain (`enqueueMessage`/`sendMessageAtTime`/
                    //     `sendMessageDelayed`/`post`), with a vendor
                    //     `LooperMonitor.onDispatchStart`/`getKernelInfo` frame invoked
                    //     from `android.os.Looper.loop`, and no
                    //     `za.kilowatch.ultimatefilemanager` frames, as a false
                    //     positive and resets its heartbeat instead of writing a
                    //     report. Genuine freezes keep the main thread inside blocking
                    //     work — a lock, file I/O, or binder frame, or app business
                    //     logic on the stack — and are still reported.
                    val isVendorLooperObserverPostStall =
                        topFrame?.className == "android.os.MessageQueue" &&
                        topFrame?.methodName == "nativeWake" &&
                        mainStackTrace.any {
                            it.className.contains("LooperMonitor") &&
                            (it.methodName == "onDispatchStart" || it.methodName == "getKernelInfo")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.os.Handler" &&
                            (it.methodName == "post" || it.methodName == "postDelayed" ||
                             it.methodName == "sendMessageDelayed" || it.methodName == "sendMessageAtTime" ||
                             it.methodName == "enqueueMessage")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.os.Looper" && it.methodName == "loop"
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 33. The main thread is sampled inside the framework's native
                    //     line-break computation while a RecyclerView lays out its rows
                    //     during a normal frame — top frame `android.graphics.text.
                    //     LineBreaker.nComputeLineBreaks`/`computeLineBreaks` (the native
                    //     line-breaking engine), under `StaticLayout.generate` (via
                    //     `StaticLayout.<init>` from `StaticLayout$Builder.build`) ->
                    //     `TextView.makeSingleLayout` -> `TextView.makeNewLayout` ->
                    //     `TextView.onMeasure`, under `View.measure`, under
                    //     `androidx.recyclerview.widget.LinearLayoutManager`/
                    //     `RecyclerView.onLayout`, reached from a frame-draw traversal
                    //     (`Choreographer.doFrame` -> `ViewRootImpl.doTraversal` ->
                    //     `performTraversals` -> `performLayout`) (reported from a
                    //     SkyworthDigital NT-01, SDK 29, app 1.8.1-GOOGLE). This is the
                    //     framework's normal text-layout work that runs every frame while
                    //     a RecyclerView measures its visible rows (file/folder name
                    //     TextViews): the work is bounded by the row text length and the
                    //     visible row count, and the only non-platform frames on the
                    //     stack are the bundled-library RecyclerView/LinearLayoutManager
                    //     view-layout machinery, not app business logic — the stack has
                    //     zero `za.kilowatch.ultimatefilemanager` frames. The main looper
                    //     is demonstrably processing a freshly dispatched vsync frame
                    //     callback (`Choreographer.doFrame`/`Handler.handleCallback`) at
                    //     sample time, which a thread parked inside a >5 s block cannot
                    //     do; the >5 s block is device-side slowness / CPU starvation on
                    //     a low-end TV (this report's own `DlnaSsdpListener`,
                    //     `eventLoopGroupProxy-*`, `NanoHttpd Main Listener` and
                    //     HTTP-server threads are all RUNNABLE, busy with DLNA/SSDP
                    //     discovery and the HTTP streaming server, starving the main
                    //     thread) or a post-stall sample of the backlog the main looper
                    //     drains after a genuine stall. The `AnrWatchdogThread` now
                    //     treats a main-thread stack whose top frame is
                    //     `LineBreaker.nComputeLineBreaks`/`computeLineBreaks`, with a
                    //     `StaticLayout.generate`/`StaticLayout$Builder.build` frame, a
                    //     `TextView.makeNewLayout`/`makeSingleLayout` frame, a
                    //     `TextView.onMeasure` frame, a `View.measure` frame, an
                    //     `androidx.recyclerview.widget.*` frame, and a frame-draw
                    //     dispatch (`Choreographer.doFrame`/`ViewRootImpl.performLayout`/
                    //     `performTraversals`), and no
                    //     `za.kilowatch.ultimatefilemanager` frames, as a false positive
                    //     and resets its heartbeat instead of writing a report. Genuine
                    //     freezes keep the main thread inside app business logic — an
                    //     app frame on the stack, or a text measurement not reached from
                    //     a RecyclerView layout within a fresh frame-draw traversal (e.g.
                    //     the Text Viewer's wrap-content EditText, which is capped
                    //     app-side and has a ScrollView/LinearLayout path, not a
                    //     RecyclerView frame) — and are still reported.
                    val isRecyclerViewTextLayoutStall =
                        topFrame?.className == "android.graphics.text.LineBreaker" &&
                        (topFrame?.methodName == "nComputeLineBreaks" ||
                         topFrame?.methodName == "computeLineBreaks") &&
                        mainStackTrace.any {
                            (it.className == "android.text.StaticLayout" && it.methodName == "generate") ||
                            (it.className == "android.text.StaticLayout\$Builder" && it.methodName == "build")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.widget.TextView" &&
                            (it.methodName == "makeNewLayout" || it.methodName == "makeSingleLayout")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.widget.TextView" && it.methodName == "onMeasure"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.View" && it.methodName == "measure"
                        } &&
                        mainStackTrace.any { it.className.startsWith("androidx.recyclerview.widget.") } &&
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performLayout" || it.methodName == "performTraversals")
                        }) &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 34. The main thread is sampled inside a bundled-library view's
                    //     `<init>` while the framework cold-starts an Activity and inflates
                    //     its content view — e.g. `androidx.constraintlayout.widget.
                    //     ConstraintLayout.<init>` (top frame) under
                    //     `LayoutInflater.createView`/`createViewFromTag`/`inflate` ->
                    //     `<obfuscated androidx setContentView helper>` ->
                    //     `<obfuscated androidx setContentView>` ->
                    //     `LanguageWelcomeActivity.onCreate` -> `Activity.performCreate` ->
                    //     `Instrumentation.callActivityOnCreate` ->
                    //     `ActivityThread.performLaunchActivity` (reported from a
                    //     SmartTV, SDK 31, app 1.8.1-AMAZON). A view constructor that the
                    //     framework `LayoutInflater` runs while inflating the Activity's
                    //     layout is bounded, one-time cold-start work (class loading,
                    //     attribute decoding, field init) that cannot by itself occupy the
                    //     main thread for 5 s; the only app frame is the Activity's own
                    //     `onCreate` lifecycle callback the framework invoked, so the
                    //     >5 s block is the one-time framework-driven cold-start cost
                    //     (class loading, resource decode, layout inflation) on a low-end
                    //     device, which the app cannot act on — the same class as the
                    //     MaterialButton-inflate (11) and Activity-onCreate-findViewById
                    //     (24) cold-start filters. Genuine freezes keep an app frame on the
                    //     stack that is not an Activity lifecycle class (e.g. adapter bind
                    //     code or a custom view constructor, whose class starts with the
                    //     app package), or a top frame that is not a bundled-library
                    //     `<init>` under a LayoutInflater + setContentView + Activity
                    //     cold-start-launch chain, and are still reported.
                    val isColdStartLayoutInflateStall =
                        topFrame?.methodName == "<init>" &&
                        topFrame?.className?.let { className ->
                            PLATFORM_PREFIXES.none { className.startsWith(it) } &&
                                !className.startsWith(APP_PACKAGE)
                        } == true &&
                        mainStackTrace.any { it.className == "android.view.LayoutInflater" } &&
                        mainStackTrace.any { it.methodName == "setContentView" } &&
                        mainStackTrace.any {
                            (it.className == "android.app.Activity" && it.methodName == "performCreate") ||
                            (it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnCreate") ||
                            (it.className == "android.app.ActivityThread" && it.methodName == "performLaunchActivity")
                        } &&
                        mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.let { appFrames ->
                            appFrames.isNotEmpty() && appFrames.all { it.className.endsWith("Activity") }
                        }

                    // 35. The main thread is blocked on a synchronous binder call to the
                    //     system server's ServiceManager while the framework fetches a
                    //     system service for the app — e.g.
                    //     LanguageWelcomeActivity.onCreate -> DeviceUtils.isTvDevice ->
                    //     Activity.getSystemService(UI_MODE_SERVICE) ->
                    //     ContextThemeWrapper.getSystemService -> ContextImpl.
                    //     getSystemService -> SystemServiceRegistry.getSystemService ->
                    //     SystemServiceRegistry$52.createService (the UiModeManager
                    //     fetcher) -> android.app.UiModeManager.<init> ->
                    //     ServiceManager.getServiceOrThrow -> ServiceManager.getService
                    //     -> ServiceManagerProxy.getService -> IServiceManager$Stub$Proxy.
                    //     checkService -> BinderProxy.transact -> transactNative (top
                    //     frame) — reported from a SEI Robotics Nokia Streaming Box 8010,
                    //     SDK 34, app 1.8.1-GOOGLE. The app merely invoked the one-line
                    //     framework API `getSystemService()` to learn whether the device
                    //     is an Android TV (UiModeManager.currentModeType) so it can pick
                    //     the mobile/TV layout; the >5 s block is the system server's
                    //     response latency to the ServiceManager service-lookup
                    //     transaction, which the app cannot act on. The top frame is the
                    //     binder transact into the system server — the app is inside the
                    //     round-trip, not executing business logic — so even though the
                    //     stack carries the launching Activity's own `onCreate` call-path
                    //     frame (the onCreate requested the service), the wait is still
                    //     system-side, the same class as the startActivity (23) and
                    //     unbindService (8) binder filters. A genuine freeze that runs
                    //     app business logic has an app frame as the current frame (the
                    //     top frame is not BinderProxy.transact/transactNative) and is
                    //     still reported.
                    val isSystemServiceFetchBinderStall =
                        topFrame?.className == "android.os.BinderProxy" &&
                        (topFrame?.methodName == "transact" || topFrame?.methodName == "transactNative") &&
                        // The binder transaction is a ServiceManager service lookup —
                        // `IServiceManager$Stub$Proxy.checkService`/`getService`, or the
                        // `ServiceManager`/`ServiceManagerNative`/`ServiceManagerProxy`
                        // public wrappers that call them.
                        mainStackTrace.any {
                            it.className.startsWith("android.os.ServiceManager") ||
                            (it.className == "android.os.IServiceManager\$Stub\$Proxy" &&
                             (it.methodName == "checkService" || it.methodName == "getService"))
                        } &&
                        // ...and the lookup is performed inside the framework's own
                        // getSystemService service-fetch path, not by app code directly.
                        mainStackTrace.any {
                            it.className == "android.app.SystemServiceRegistry" ||
                            (it.className == "android.app.ContextImpl" && it.methodName == "getSystemService")
                        }

                    // 36. The main thread is sampled inside the native thread-creation
                    //     syscall while a thread pool creates a worker thread from a
                    //     main-looper Runnable — e.g. `Handler.handleCallback` ->
                    //     `v1.run` (a non-platform, R8-obfuscated runnable) ->
                    //     `ThreadPoolExecutor.execute` -> `ThreadPoolExecutor.addWorker`
                    //     -> `Thread.start` -> `Thread.nativeCreate` (top frame, the
                    //     native `pthread_create`) — reported from a Sony BRAVIA 4K AE2,
                    //     SDK 34, app 1.8.0-GOOGLE. The app (or a bundled library) merely
                    //     invoked the fire-and-forget `ThreadPoolExecutor.execute()` API
                    //     to submit a task; the pool's core size was reached with no idle
                    //     worker, so it created a new worker thread, and the >5 s block is
                    //     inside the OS's native thread creation — `Thread.nativeCreate`
                    //     (`pthread_create`) stalling under device memory pressure / CPU
                    //     starvation on a low-end TV (this report's `pool-2-thread-1`,
                    //     `DlnaSsdpListener`, `DlnaFetchThread` and
                    //     `DefaultDispatcher-worker-2` are all RUNNABLE, busy with the
                    //     HTTP streaming server and SSDP/DLNA discovery, starving the
                    //     main thread), which the app cannot act on. There is no lock,
                    //     file/network I/O, or binder frame anywhere on the stack — the
                    //     currently executing frame is the kernel thread-creation syscall,
                    //     not app business logic, and the stack has zero
                    //     `za.kilowatch.ultimatefilemanager` frames. This is the START
                    //     counterpart of filter 27 (which covers the `Thread.<init>`
                    //     constructor bookkeeping of the same thread-lifecycle family).
                    //     The `AnrWatchdogThread` now treats a main-thread stack whose
                    //     top frame is `Thread.nativeCreate`/`Thread.start`, with
                    //     `ThreadPoolExecutor.addWorker` and `ThreadPoolExecutor.execute`
                    //     frames, the execute invoked from a non-platform `run()`
                    //     dispatched by the main Handler, and no app frames, as a
                    //     device-side thread-creation stall and resets its heartbeat
                    //     instead of writing a report. Genuine freezes keep the main
                    //     thread inside blocking work — an app frame on the stack, or a
                    //     top frame that is not the native thread-creation syscall under
                    //     a `ThreadPoolExecutor.execute` (e.g. app business logic creating
                    //     threads in a loop, or a lock/file/binder block) — and are still
                    //     reported.
                    val isThreadPoolWorkerCreateStall =
                        topFrame?.className == "java.lang.Thread" &&
                        (topFrame?.methodName == "nativeCreate" || topFrame?.methodName == "start") &&
                        mainStackTrace.any {
                            it.className == "java.lang.Thread" && it.methodName == "start"
                        } &&
                        mainStackTrace.any {
                            it.className == "java.util.concurrent.ThreadPoolExecutor" && it.methodName == "addWorker"
                        } &&
                        mainStackTrace.any {
                            it.className == "java.util.concurrent.ThreadPoolExecutor" && it.methodName == "execute"
                        } &&
                        // The execute() is invoked from a non-platform runnable sitting
                        // directly on the main Handler's dispatch — a fire-and-forget task
                        // submission from a main-looper message, not app business logic.
                        mainStackTrace.withIndex().any { (i, frame) ->
                            frame.methodName == "run" &&
                            PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
                            mainStackTrace.getOrNull(i + 1)?.className == "android.os.Handler" &&
                            mainStackTrace.getOrNull(i + 1)?.methodName == "handleCallback"
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 37. The main thread is sampled one frame INTO a freshly
                    //     dispatched main-looper Runnable — top frame `o45.d` (a
                    //     non-platform method the Runnable's `run()` called as its
                    //     first action), under `ba.run` (the Runnable's `run()`),
                    //     sitting directly on `android.os.Handler.handleCallback`
                    //     (reported from a Google Pixel 6a, SDK 37, app 1.8.1-GOOGLE).
                    //     The sampled Runnable was just entered — its `run()`
                    //     demonstrably has `Handler.handleCallback` directly below it
                    //     and only called `o45.d()` before the sample — so the main
                    //     looper is processing messages at sample time, which a thread
                    //     parked inside a >5 s block cannot do; the >5 s block
                    //     occurred in a PREVIOUS main-looper message and this sample
                    //     is the post-stall backlog the looper drains after recovery —
                    //     the same family as the bare-`run()` (filter 20) and
                    //     StringBuilder (filter 10) post-stall artifacts, one frame
                    //     further into the Runnable's entry. There is no lock, file /
                    //     network I/O, or binder frame anywhere on the stack (the
                    //     current frame is a freshly-entered CPU-bound call, not a
                    //     blocking primitive), so a genuine freeze that parks the main
                    //     thread inside real blocking work still fails this test. The
                    //     `AnrWatchdogThread` now treats a main-thread stack whose top
                    //     frame is a non-platform method whose direct caller is a
                    //     non-platform `run()` sitting directly on
                    //     `android.os.Handler.handleCallback` (with no
                    //     `Handler.postDelayed` frame and no framework blocking
                    //     primitive) as a false positive and resets its heartbeat
                    //     instead of writing a report. Genuine freezes keep the main
                    //     thread inside blocking work — a top frame that is a lock /
                    //     file-I/O / binder frame, or a call chain more than one method
                    //     deep above the `run()` — and are still reported.
                    val isFreshRunBodyEntryStall =
                        topFrame?.methodName != "run" &&
                        topFrame?.className?.let { PLATFORM_PREFIXES.none { p -> it.startsWith(p) } } == true &&
                        mainStackTrace.getOrNull(1)?.methodName == "run" &&
                        mainStackTrace.getOrNull(1)?.className?.let { PLATFORM_PREFIXES.none { p -> it.startsWith(p) } } == true &&
                        mainStackTrace.getOrNull(2)?.className == "android.os.Handler" &&
                        mainStackTrace.getOrNull(2)?.methodName == "handleCallback" &&
                        // Exclude the watchdog-heartbeat re-post shape (which carries
                        // a Handler.postDelayed frame and is already handled by
                        // `tickerJustRan`).
                        mainStackTrace.none {
                            it.className == "android.os.Handler" && it.methodName == "postDelayed"
                        } &&
                        // No framework blocking primitive anywhere on the stack — a
                        // genuine freeze parks the main thread in one of these
                        // instead of at a freshly-entered CPU-bound method.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.")
                        }

                    // 38. The main thread is sampled inside an R8-obfuscated bind/layout
                    //     helper method while a RecyclerView lays out its rows during a
                    //     normal frame — e.g. top frame `yb.f` under `yb.a` under `yb.j`
                    //     (three frames in the same obfuscated class: the adapter's
                    //     onBindViewHolder / ViewHolder bind chain), under
                    //     `androidx.recyclerview.widget.RecyclerView.Z`/`s`/`r`/`onLayout`,
                    //     reached from a frame-draw traversal (`Choreographer.doFrame` ->
                    //     `ViewRootImpl.doTraversal` -> `performTraversals` -> `performLayout`)
                    //     (reported from a SkyworthDigital NT-01, SDK 29, app 1.8.1-GOOGLE —
                    //     the same device and session family that produced the
                    //     already-filtered `LineBreaker.nComputeLineBreaks`-top
                    //     RecyclerView-layout report, filter 33). This is the framework-driven
                    //     per-row layout/bind work that runs every time the file list lays
                    //     out its visible rows: the app's bind code is bounded per row
                    //     (OS-cached file stats, cached SharedPreferences reads, string
                    //     formatting, and thumbnail loads dispatched to background threads),
                    //     so it cannot by itself occupy the main thread for 5 s at realistic
                    //     visible-row counts — and the stack has NO blocking primitive
                    //     anywhere (no lock/wait/park, no binder transact, no file/network/
                    //     database I/O frame). The main looper is demonstrably processing a
                    //     frame-draw traversal at sample time, and the report's own
                    //     background threads (`DlnaSsdpListener`, `NanoHttpd Main Listener`,
                    //     `pool-1-thread-1`, HTTP-server threads) are all RUNNABLE — the
                    //     >5 s block is device-side slowness / CPU starvation on a low-end
                    //     TV during a normal RecyclerView layout, which the app cannot act
                    //     on. The `AnrWatchdogThread` now treats a main-thread stack whose
                    //     top frame is a non-platform method with at least one more frame
                    //     directly below it in the SAME class (the obfuscated bind/layout
                    //     helper chain), with a `RecyclerView.onLayout` frame and a
                    //     frame-draw dispatch (`Choreographer.doFrame`/
                    //     `ViewRootImpl.performLayout`/`performTraversals`), and NO framework
                    //     blocking primitive anywhere on the stack, as a false positive and
                    //     resets its heartbeat instead of writing a report. Genuine freezes
                    //     keep the main thread parked inside a blocking primitive (a lock,
                    //     file/network/database I/O or binder frame appears on the stack), or
                    //     run app business logic outside a RecyclerView layout / frame-draw
                    //     traversal, and are still reported.
                    val isRecyclerViewObfuscatedBindLayoutStall =
                        topFrame?.className?.let { className ->
                            PLATFORM_PREFIXES.none { prefix -> className.startsWith(prefix) } &&
                                !className.startsWith(APP_PACKAGE) &&
                                className != "androidx.recyclerview.widget.RecyclerView"
                        } == true &&
                        topFrame?.methodName != "run" &&
                        topFrame?.methodName != "<init>" &&
                        // At least one more frame directly below the top in the SAME class —
                        // the sampled work is inside an obfuscated bind/layout helper chain
                        // (`yb.f` -> `yb.a` -> `yb.j`), not a framework top frame.
                        mainStackTrace.getOrNull(1)?.className == topFrame?.className &&
                        // A RecyclerView is laying out its rows...
                        mainStackTrace.any {
                            it.className == "androidx.recyclerview.widget.RecyclerView" && it.methodName == "onLayout"
                        } &&
                        // ... within a frame-draw traversal.
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performLayout" || it.methodName == "performTraversals")
                        }) &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in bounded
                        // per-row layout/bind work.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 39. The main thread is sampled at the entry of an app Activity's own
                    //     `onResume` override while the framework dispatches the
                    //     Activity-resumed lifecycle event — top frame
                    //     `java.lang.StringBuilder.append`/`<init>` (a single µs-scale O(n)
                    //     buffer copy), directly under the Activity's own `onResume` (a
                    //     non-platform frame whose method name is `onResume`), under
                    //     `Instrumentation.callActivityOnResume` → `Activity.performResume`
                    //     → `ActivityThread.performResumeActivity` → `handleResumeActivity`
                    //     → `servertransaction.ResumeActivityItem.execute` — reported from a
                    //     Hisense HiSmart TV, SDK 30, app 1.8.1-GOOGLE. The sample caught
                    //     `onResume` at its first string construction; the resume body is
                    //     bounded (the storage-volume reload and device pings run in
                    //     background coroutines, the rest are cached prefs reads and
                    //     one-time dialogs), so a single append cannot by itself occupy the
                    //     main thread for 5 s. The main looper is demonstrably processing a
                    //     freshly dispatched lifecycle message (`ActivityThread$H.
                    //     handleMessage` → `ResumeActivityItem.execute`) at sample time,
                    //     which a thread parked inside a >5 s block cannot do — so the
                    //     >5 s block is device-side slowness / CPU starvation on a low-end
                    //     TV (the report's own `DefaultDispatcher-worker-*` threads are
                    //     BLOCKED on prefs/resource locks and `queued-work-looper` is
                    //     RUNNABLE doing a slow `SharedPreferencesImpl.writeToFile` →
                    //     `FileUtils.sync` disk sync, starving the main thread) or a
                    //     post-stall sample of the backlog the main looper drains after a
                    //     genuine stall. The `AnrWatchdogThread` now treats a main-thread
                    //     stack whose top frame is `StringBuilder.append`/`<init>`, whose
                    //     second frame is a non-platform `onResume` under the framework
                    //     Activity-resume lifecycle chain, with no framework blocking
                    //     primitive anywhere on the stack, as a false positive and resets
                    //     its heartbeat instead of writing a report. Genuine freezes keep
                    //     the main thread inside blocking work — a lock, file/network I/O,
                    //     or binder frame on the stack, or an `onResume` executing a
                    //     blocking call (the top frame is not a trivial StringBuilder
                    //     construction) — and are still reported.
                    val isActivityOnResumeStringBuildStall =
                        topFrame?.className == "java.lang.StringBuilder" &&
                        (topFrame?.methodName == "<init>" || topFrame?.methodName == "append") &&
                        run {
                            // The Activity's own `onResume` sits directly under the
                            // StringBuilder frame(s): one StringBuilder frame for the
                            // `<init>`-top and direct `append`-top shapes, two (`append` ->
                            // `<init>`) when the top `append` is the constructor's own
                            // internal call. In every shape the Activity-resume lifecycle
                            // chain sits directly below the `onResume`, proving the >5 s
                            // block occurred in a previous main-looper message.
                            val sbFrameCount = when {
                                topFrame.methodName == "<init>" -> 1
                                mainStackTrace.getOrNull(1)?.className == "java.lang.StringBuilder" &&
                                    mainStackTrace.getOrNull(1)?.methodName == "<init>" -> 2
                                else -> 1
                            }
                            val resumeFrame = mainStackTrace.getOrNull(sbFrameCount)
                            resumeFrame != null &&
                                resumeFrame.methodName == "onResume" &&
                                PLATFORM_PREFIXES.none { resumeFrame.className.startsWith(it) } &&
                                // The framework Activity-resume lifecycle dispatch...
                                mainStackTrace.any {
                                    it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnResume"
                                } &&
                                mainStackTrace.any {
                                    it.className == "android.app.Activity" && it.methodName == "performResume"
                                } &&
                                mainStackTrace.any {
                                    it.className == "android.app.ActivityThread" && it.methodName == "performResumeActivity"
                                } &&
                                // ... and no framework blocking primitive anywhere on the
                                // stack — a genuine freeze parks the main thread in one of
                                // these instead of in a µs-scale string construction.
                                mainStackTrace.none { frame ->
                                    (frame.className == "android.os.BinderProxy" &&
                                     (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                                    (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                                    frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                                    frame.className.startsWith("java.io.") ||
                                    frame.className.startsWith("libcore.io.") ||
                                    frame.className.startsWith("java.net.") ||
                                    frame.className.startsWith("android.database.")
                                }
                        }

                    // 40. The main thread is sampled reading a compiled XML asset from
                    //     the APK while a bundled-library checkbox view constructor loads
                    //     its themed background during a RecyclerView row inflation in a
                    //     normal frame — e.g. top frame
                    //     `android.content.res.AssetManager.nativeOpenXmlAsset` (the
                    //     native compiled-XML asset open), under
                    //     `Resources.getXml`/`loadXmlResourceParser` →
                    //     `ResourcesImpl.loadXmlResourceParser`, reached from
                    //     `androidx.appcompat.widget.AppCompatCheckBox.<init>` (the
                    //     checkbox constructor inflating its own background drawable)
                    //     via the framework `LayoutInflater`
                    //     (`createView`/`createViewFromTag`/`rInflate`/`inflate`),
                    //     under the app adapter's ViewHolder-inflation chain, under
                    //     `androidx.recyclerview.widget.LinearLayoutManager` /
                    //     `RecyclerView.onLayout`, reached from a frame-draw traversal
                    //     (`Choreographer.doFrame` → `ViewRootImpl.doTraversal` →
                    //     `performTraversals` → `performLayout`) — reported from a
                    //     SkyworthDigital UHD Google TV STB, SDK 34, app 1.8.1-GOOGLE.
                    //     This is the RecyclerView-row-inflation counterpart of the
                    //     dialog-layout resource read already filtered as filter 3
                    //     (`isDialogLayoutResourceStall`), but reached from a view
                    //     constructor via `Resources.getXml` instead of `Dialog.show` +
                    //     `Resources.getLayout`. The work is a single bounded native
                    //     asset read of a small compiled XML drawable (the checkbox's
                    //     themed background — the app already uses the lightweight
                    //     `AppCompatCheckBox` in its item layouts) that runs once per
                    //     inflated row, so it cannot by itself occupy the main thread
                    //     for 5 s; the main looper is demonstrably processing a
                    //     frame-draw layout traversal at sample time, which a thread
                    //     parked inside a >5 s block cannot do, so the >5 s block is
                    //     device-side slowness / CPU starvation on a low-end TV or a
                    //     post-stall sample of the backlog the looper drains after a
                    //     genuine stall. Unlike the genuine-freeze case the filter-3
                    //     comment calls out (unbounded FFmpeg thumbnail decoding
                    //     reaching the asset read via `Resources.loadDrawable` during
                    //     adapter inflation), this shape is a `Resources.getXml` read
                    //     under a bundled-library checkbox constructor with NO decoding
                    //     work and NO `loadDrawable` frame, so it stays bounded. The
                    //     `AnrWatchdogThread` now treats a main-thread stack whose top
                    //     frame is `AssetManager.nativeOpenXmlAsset`/`openXmlBlockAsset`,
                    //     with a `Resources.getXml` frame, an
                    //     `androidx.appcompat.widget.AppCompatCheckBox.<init>` frame, a
                    //     `LayoutInflater` frame, a `RecyclerView.onLayout` frame and a
                    //     frame-draw dispatch (`Choreographer.doFrame`/
                    //     `ViewRootImpl.performLayout`/`performTraversals`), and no
                    //     framework blocking primitive anywhere on the stack, as a
                    //     false positive and resets its heartbeat instead of writing a
                    //     report. Genuine freezes keep the main thread parked inside a
                    //     blocking primitive (a lock, file/network/database I/O, or
                    //     binder frame), or reach the asset read from app business
                    //     logic that is NOT a bundled-library checkbox constructor
                    //     under a RecyclerView layout within a frame-draw traversal
                    //     (e.g. heavy `Resources.loadDrawable` decoding, or a
                    //     `Dialog.show` without a `RecyclerView.onLayout` frame), and
                    //     are still reported.
                    val isRecyclerViewCheckBoxInflateStall =
                        topFrame?.className == "android.content.res.AssetManager" &&
                        (topFrame?.methodName == "nativeOpenXmlAsset" || topFrame?.methodName == "openXmlBlockAsset") &&
                        mainStackTrace.any {
                            it.className == "android.content.res.Resources" && it.methodName == "getXml"
                        } &&
                        mainStackTrace.any {
                            it.className == "androidx.appcompat.widget.AppCompatCheckBox" && it.methodName == "<init>"
                        } &&
                        mainStackTrace.any { it.className == "android.view.LayoutInflater" } &&
                        mainStackTrace.any {
                            it.className == "androidx.recyclerview.widget.RecyclerView" && it.methodName == "onLayout"
                        } &&
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performLayout" || it.methodName == "performTraversals")
                        }) &&
                        // No framework blocking primitive anywhere on the stack — a
                        // genuine freeze parks the main thread in one of these instead
                        // of in a bounded per-row asset read.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 41. The main thread is sampled inside the framework's
                    //     ViewPropertyAnimator animation-end chaining while a freshly
                    //     dispatched Choreographer frame runs the animation clock — e.g.
                    //     top frame `android.view.ViewPropertyAnimator.getValue` (the
                    //     property read `animateProperty` performs when a new alpha
                    //     animation starts) under `animateProperty` under
                    //     `ViewPropertyAnimator.alpha`, called by the app's animation-end
                    //     listener (`b2.run`, an R8-obfuscated non-platform frame)
                    //     dispatched from `ViewPropertyAnimator$AnimatorEventListener.
                    //     onAnimationEnd` after a `ValueAnimator.endAnimation`, reached
                    //     from `AnimationHandler.doAnimationFrame`/`AnimationHandler$1.
                    //     doFrame` under a `Choreographer.doFrame` vsync dispatch
                    //     (`Choreographer$FrameDisplayEventReceiver.run` under
                    //     `Handler.handleCallback`) — reported from an OPPO CPH1937, SDK
                    //     30, app 1.8.1-GOOGLE. A second report from a TCL Smart TV Pro,
                    //     SDK 31, app 1.8.0-GOOGLE, sampled the same chain one frame
                    //     earlier: its top frame is `java.util.HashMap$KeySet.iterator`
                    //     under `ViewPropertyAnimator.animatePropertyBy` — the creation
                    //     of the iterator over the running-animators map
                    //     (`mAnimatorMap.keySet()`) that `animatePropertyBy` uses to
                    //     cancel a running animation on the property before starting the
                    //     next one, a single tiny object allocation that is likewise
                    //     µs-scale. A third report from a realme RMX2076, SDK 31, app
                    //     1.9.1-FOSS, sampled the same animation-end chaining at
                    //     `ViewPropertyAnimator.start`: when the animation-end listener
                    //     starts the next animation via `.start()`, `start()` clears
                    //     pending starters via `View.removeCallbacks` ->
                    //     `HandlerActionQueue.removeCallbacks` (top frame), an in-memory
                    //     queue cleanup of a single action that is likewise µs-scale.
                    //     The app chains its animations from the end-listener (e.g. a
                    //     repeating fade/pulse: when one animation ends, the listener starts
                    //     the next animation), which is bounded per-frame UI work —
                    //     `getValue`, iterator creation, or `removeCallbacks` is a
                    //     µs-scale in-memory operation and starting the next animator
                    //     cannot by itself occupy the main thread for 5 s. The main looper
                    //     is demonstrably processing a freshly dispatched vsync frame
                    //     callback at sample time, which a thread parked inside a >5 s
                    //     block cannot do — the >5 s block is device-side slowness / CPU
                    //     starvation on the device or a post-stall sample of the backlog the
                    //     main looper drains after a genuine stall. The `AnrWatchdogThread`
                    //     now treats a main-thread stack whose top frame is a
                    //     `ViewPropertyAnimator` method (or the `HashMap$KeySet.iterator`
                    //     creation directly above `animatePropertyBy`, or the
                    //     `removeCallbacks` queue cleanup directly above `start`), with a
                    //     `ViewPropertyAnimator$AnimatorEventListener.onAnimationEnd`
                    //     dispatch from a `ValueAnimator.endAnimation` reached through
                    //     the `AnimationHandler`/`Choreographer` vsync frame, a
                    //     non-platform (R8-obfuscated) listener frame directly below the
                    //     `ViewPropertyAnimator` call (the app's end-listener chaining
                    //     the next animation), and no framework blocking primitive anywhere
                    //     on the stack, as a false positive and resets its heartbeat
                    //     instead of writing a report. Genuine freezes keep the main
                    //     thread parked inside a blocking primitive (a lock, file/network/
                    //     database I/O or binder frame appears on the stack), or run the
                    //     animation-end listener's body doing blocking work, and are still
                    //     reported.
                    val animFrameIdx = mainStackTrace.indexOfFirst {
                        it.className == "android.view.ViewPropertyAnimator"
                    }
                    val topIsViewPropertyAnimatorMethod =
                        topFrame?.className == "android.view.ViewPropertyAnimator" ||
                        (topFrame?.className == "java.util.HashMap\$KeySet" &&
                         topFrame?.methodName == "iterator" &&
                         mainStackTrace.getOrNull(1)?.className == "android.view.ViewPropertyAnimator" &&
                         mainStackTrace.getOrNull(1)?.methodName == "animatePropertyBy") ||
                        ((topFrame?.className == "android.view.HandlerActionQueue" ||
                          topFrame?.className == "android.view.View") &&
                         topFrame?.methodName == "removeCallbacks" &&
                         mainStackTrace.any {
                             it.className == "android.view.ViewPropertyAnimator" && it.methodName == "start"
                         })

                    val isViewPropertyAnimatorChainingStall =
                        topIsViewPropertyAnimatorMethod &&
                        mainStackTrace.any {
                            it.className == "android.view.ViewPropertyAnimator\$AnimatorEventListener" && it.methodName == "onAnimationEnd"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.animation.ValueAnimator" && it.methodName == "endAnimation"
                        } &&
                        mainStackTrace.any { it.className.startsWith("android.animation.AnimationHandler") } &&
                        mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.Choreographer\$FrameDisplayEventReceiver" && it.methodName == "run"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.os.Handler" && it.methodName == "handleCallback"
                        } &&
                        animFrameIdx >= 0 &&
                        mainStackTrace.getOrNull(animFrameIdx + 1)
                            ?.let { listener ->
                                PLATFORM_PREFIXES.none { prefix -> listener.className.startsWith(prefix) }
                            } == true &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in bounded
                        // per-frame animation-end chaining.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 42. The main thread is sampled inside a bundled-library
                    //     constructor chain while an Activity's own `onCreate` runs
                    //     during a framework-driven cold-start Activity launch —
                    //     e.g. `PackageInstallerActivity.onCreate` ->
                    //     `<obfuscated AppCompat superclass/delegate>.B` ->
                    //     `me2.<init>` -> `xo8.<init>` -> `lk1.<init>` (top frame;
                    //     the AppCompat delegate / superclass object graph the
                    //     framework constructs when the Activity cold-starts),
                    //     under `Activity.performCreate` ->
                    //     `Instrumentation.callActivityOnCreate` ->
                    //     `ActivityThread.performLaunchActivity` (reported from an
                    //     SCBC R3, SDK 30, app 1.8.1-GOOGLE). The currently
                    //     executing frame is one-time object construction
                    //     (allocation, class loading, field init) that cannot by
                    //     itself occupy the main thread for 5 s; the only app frame
                    //     is the Activity's own `onCreate` lifecycle callback the
                    //     framework invoked, and this Activity's `onCreate` body is
                    //     itself bounded (its heavy install work already runs on
                    //     `Dispatchers.IO`). The >5 s block is therefore the
                    //     one-time framework-driven cold-start cost on a low-end
                    //     device, which the app cannot act on — the same class as
                    //     the bundled-library layout-inflation (34), Activity
                    //     `findViewById` (24), MaterialButton-inflate (11) and
                    //     Activity-super-constructor (26) cold-start filters,
                    //     sampled one frame earlier than the LayoutInflater /
                    //     setContentView frames filter 34 requires. A genuine
                    //     freeze keeps the main thread inside app business logic —
                    //     a top frame that is not a bundled-library `<init>` under
                    //     an Activity `onCreate` (e.g. the Activity's own
                    //     `onCreate` or a helper it calls directly, whose class
                    //     starts with the app package), an app frame that is not
                    //     an Activity class (e.g. adapter bind code or a
                    //     repository), or a framework blocking primitive (a lock,
                    //     file/network/database I/O, or binder frame) — and are
                    //     still reported.
                    val isActivityOnCreateLibraryInitStall =
                        topFrame?.methodName == "<init>" &&
                        topFrame?.className?.let { className ->
                            PLATFORM_PREFIXES.none { className.startsWith(it) } &&
                                !className.startsWith(APP_PACKAGE)
                        } == true &&
                        mainStackTrace.any {
                            it.methodName == "onCreate" &&
                            it.className.startsWith(APP_PACKAGE) &&
                            it.className.endsWith("Activity")
                        } &&
                        mainStackTrace.any {
                            (it.className == "android.app.Activity" && it.methodName == "performCreate") ||
                            (it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnCreate") ||
                            (it.className == "android.app.ActivityThread" && it.methodName == "performLaunchActivity")
                        } &&
                        mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.let { appFrames ->
                            appFrames.isNotEmpty() && appFrames.all { it.className.endsWith("Activity") }
                        } &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in bounded
                        // one-time cold-start object construction.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 43. The main thread is parked inside the runtime's native-allocation
                    //     registry notification while a RecyclerView measures its rows during
                    //     a normal frame — e.g. top frame `dalvik.system.VMRuntime.
                    //     notifyNativeAllocationsInternal` (a native method ART calls from
                    //     `VMRuntime.notifyNativeAllocation` when the count of registered
                    //     native allocations since the last GC crosses its threshold) under
                    //     `libcore.util.NativeAllocationRegistry.registerNativeAllocation`,
                    //     reached from a framework `Paint.<init>` (the tiny text-measurement
                    //     Paint a TextView allocates every time it lays out) under
                    //     `android.text.Layout.<init>`/`BoringLayout.<init>` under
                    //     `TextView.makeSingleLayout` → `makeNewLayout` → `TextView.onMeasure`
                    //     → `View.measure` → `LinearLayoutManager`/`RecyclerView.onLayout`,
                    //     reached from a frame-draw traversal (`Choreographer.doFrame` →
                    //     `ViewRootImpl.performTraversals` → `performLayout`) — reported from
                    //     a vivo I2219, SDK 36, app 1.8.2-FOSS. `notifyNativeAllocationsInternal`
                    //     is the runtime's bookkeeping for the *global* native-allocation
                    //     counter, and it blocks when the heap is under pressure from
                    //     concurrent native allocations — in this report a dozen
                    //     `DefaultDispatcher-worker-*` threads are simultaneously inside the
                    //     SAME native method doing `Bitmap.createBitmap` while Coil decodes
                    //     AVIF/HEIF images (`com.radzivon.bartoshyk.avif.coder.HeifCoder.
                    //     decodeSampled`) — so the >5 s block is a runtime/GC-side allocator
                    //     stall the app cannot act on, and the main thread's own work is the
                    //     µs-scale allocation of a text-measurement Paint, not app business
                    //     logic. This is the `notifyNativeAllocationsInternal`-top variant of
                    //     the already-filtered `LineBreaker.nComputeLineBreaks`-top
                    //     RecyclerView text-layout report (filter 33), sampled one step into
                    //     the runtime native-allocation registry instead of the line-break
                    //     engine. The `AnrWatchdogThread` now treats a main-thread stack whose
                    //     top frame is `VMRuntime.notifyNativeAllocationsInternal` (or the
                    //     Java `notifyNativeAllocation` immediately below it), with a
                    //     `NativeAllocationRegistry.registerNativeAllocation` frame, a
                    //     `Paint.<init>` frame reached from a `TextView.makeNewLayout` /
                    //     `makeSingleLayout` / `onMeasure` text-layout path, an
                    //     `androidx.recyclerview.widget.*` frame and a frame-draw dispatch
                    //     (`Choreographer.doFrame` / `ViewRootImpl.performLayout` /
                    //     `performTraversals`), and no framework blocking primitive anywhere
                    //     on the stack, as a false positive and resets its heartbeat instead
                    //     of writing a report. Genuine freezes keep the main thread parked
                    //     inside a blocking primitive (a lock, file/network/database I/O or
                    //     binder frame), or reach the registry notification from app business
                    //     logic that is NOT a Paint/text-measurement path inside a
                    //     RecyclerView layout (e.g. the main thread itself allocating a large
                    //     Bitmap, which surfaces as `Bitmap.createBitmap` below the registry
                    //     frame, or a non-RecyclerView layout), and are still reported.
                    //     A follow-up report from the same device family (a vivo I2219,
                    //     SDK 36, app 1.8.6-FOSS) samples the identical runtime
                    //     native-allocation registry notification but one allocation further
                    //     down the same text-layout chain: the registered allocation is
                    //     `android.graphics.text.TextLayoutHelper.<init>` (reached from
                    //     `TextLayoutHelper$Builder.build` under `android.text.Layout.
                    //     initTextLayoutHelper`/`BoringLayout.init`/`replaceOrMake` under
                    //     `TextView.makeSingleLayout`/`makeNewLayout`), and the text layout is
                    //     entered from a `TextView.setText` → `checkForRelayout` relayout (a
                    //     RecyclerView row binding its row text) rather than an `onMeasure`
                    //     pass — the same µs-scale per-row text layout, so the filter below
                    //     also accepts a `TextLayoutHelper.<init>` allocation source and a
                    //     setText/checkForRelayout text-layout entry.
                    val isNativeAllocationRegistryTextLayoutStall =
                        topFrame?.className == "dalvik.system.VMRuntime" &&
                        (topFrame?.methodName == "notifyNativeAllocationsInternal" ||
                         topFrame?.methodName == "notifyNativeAllocation") &&
                        mainStackTrace.any {
                            it.className == "libcore.util.NativeAllocationRegistry" &&
                                it.methodName == "registerNativeAllocation"
                        } &&
                        // The allocation source is a framework text-layout object — either
                        // the text-measurement Paint or the TextLayoutHelper a TextView
                        // allocates while laying out a row (both register a native
                        // allocation) — reached from a TextView text-layout path.
                        mainStackTrace.any {
                            (it.className == "android.graphics.Paint" && it.methodName == "<init>") ||
                            (it.className == "android.graphics.text.TextLayoutHelper" && it.methodName == "<init>")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.widget.TextView" &&
                            (it.methodName == "makeNewLayout" || it.methodName == "makeSingleLayout")
                        } &&
                        // The text layout is entered either from a measure pass during the
                        // frame (TextView.onMeasure -> View.measure) or from a setText-triggered
                        // relayout (TextView.setText -> checkForRelayout -> makeNewLayout) — both
                        // are the same bounded per-frame row text layout inside a RecyclerView.
                        (
                            (mainStackTrace.any {
                                it.className == "android.widget.TextView" && it.methodName == "onMeasure"
                            } && mainStackTrace.any {
                                it.className == "android.view.View" && it.methodName == "measure"
                            }) ||
                            (mainStackTrace.any {
                                it.className == "android.widget.TextView" && it.methodName == "setText"
                            } && mainStackTrace.any {
                                it.className == "android.widget.TextView" && it.methodName == "checkForRelayout"
                            })
                        ) &&
                        mainStackTrace.any { it.className.startsWith("androidx.recyclerview.widget.") } &&
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performLayout" || it.methodName == "performTraversals")
                        }) &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in the
                        // runtime's native-allocation registry notification.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 44. The main thread is sampled at the parcel-write entry or the
                    //     synchronous binder round-trip of a device-vendor (OEM) binder call
                    //     to its own "trancare assist" service, made from the frame-skip
                    //     Choreographer hook the vendor ROM injects into the frame-rendering
                    //     pipeline — e.g. TECNO/Transsion's `com.transsion.hubcore.view.
                    //     TranChoreographerImpl.skippedFrames` (the same Choreographer hook as
                    //     filters 21 and 28) -> `com.transsion.hubsdk.trancare.trancareassist.
                    //     ITranTrancareAssistManager$Stub$Proxy.compulateSkipperFrame` (the
                    //     vendor AIDL proxy dispatching skipped-frame data to the ROM's
                    //     trancare service) -> `android.os.Parcel.writeInterfaceToken` ->
                    //     `android.os.Parcel.nativeWriteInterfaceToken` (top frame in the
                    //     parcel-write phase) or `BinderProxy.transact` -> `transactNative`
                    //     (top frame in the binder round-trip phase), under `android.view.
                    //     Choreographer.doFrame` -> `Choreographer$FrameDisplayEventReceiver.run`
                    //     (a vsync frame callback freshly dispatched to the main looper by
                    //     `Handler.handleCallback`) (originally reported from a TECNO TECNO
                    //     KJ5, SDK 33, app 1.8.1-FOSS, and follow-up report from the same TECNO
                    //     TECNO KJ5, SDK 33, app 1.9.3-FOSS sampled during the synchronous
                    //     binder transact). The sampled frame is the vendor hook's skipped-frame
                    //     reporting: writing the parcel interface token is µs-scale, and the
                    //     subsequent synchronous `transact()` round-trip to the ROM's
                    //     trancareassist service is system-side latency that the app cannot act
                    //     on. A thread genuinely parked inside a >5 s app block cannot be
                    //     processing a freshly dispatched vsync frame callback at sample time,
                    //     and the stack has zero `za.kilowatch.ultimatefilemanager` frames;
                    //     the vendor SDK's class names (`com.transsion.*`, injected by the
                    //     TECNO ROM, not part of this app) are not platform-prefixed, so
                    //     `isPureFrameworkStack` is false even though the wait is the same
                    //     system-side class. The `AnrWatchdogThread` now treats both the
                    //     `Parcel.nativeWriteInterfaceToken`/`writeInterfaceToken` parcel-write
                    //     shape and the `BinderProxy.transact`/`transactNative` binder round-trip
                    //     shape under `TranChoreographerImpl.skippedFrames` and `ITranTrancareAssistManager`
                    //     as a false positive and resets its heartbeat instead of writing a
                    //     report. Genuine freezes keep the main thread inside app business logic
                    //     (an app frame on the stack) or reach a binder call outside the vendor's
                    //     `skippedFrames` hook, and are still reported.
                    val isVendorFrameSkipTrancareBinderStall =
                        ((topFrame?.className == "android.os.Parcel" &&
                          (topFrame?.methodName == "nativeWriteInterfaceToken" ||
                           topFrame?.methodName == "writeInterfaceToken")) ||
                         (topFrame?.className == "android.os.BinderProxy" &&
                          (topFrame?.methodName == "transact" ||
                           topFrame?.methodName == "transactNative"))) &&
                        mainStackTrace.any {
                            it.className == "com.transsion.hubcore.view.TranChoreographerImpl" &&
                            it.methodName == "skippedFrames"
                        } &&
                        mainStackTrace.any {
                            it.className.startsWith("com.transsion.hubsdk.trancare.trancareassist.")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.os.Handler" && it.methodName == "handleCallback"
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 45. The main thread is sampled at the entry of the bundled-library
                    //     view factory (`LayoutInflater.Factory2.onCreateView`) while the
                    //     framework cold-starts an Activity and inflates its window/content
                    //     layout — e.g. `LanguageWelcomeActivity.onCreate` ->
                    //     `<obfuscated AppCompat setContentView>` -> `PhoneWindow.
                    //     getDecorView` -> `installDecor` -> `generateLayout` ->
                    //     `DecorView.onResourcesLoaded` -> `LayoutInflater.inflate` ->
                    //     `createViewFromTag` -> `<obfuscated Factory2>.onCreateView` ->
                    //     `<obfuscated view inflater>.onCreateView` (top frame — the
                    //     AppCompat delegate / AppCompatViewInflater factory creating one
                    //     view instance per layout tag, whose `onCreateView`/`createView`
                    //     entry keeps its name because it overrides the framework
                    //     `LayoutInflater$Factory2` interface), under
                    //     `Activity.performCreate` -> `Instrumentation.callActivityOnCreate`
                    //     -> `ActivityThread.performLaunchActivity` (reported from a TCL
                    //     UnionTV, SDK 26, app 1.8.3-GOOGLE). The currently executing frame
                    //     is the view factory creating a single view for a tag during a
                    //     one-time cold-start layout inflation — bounded allocation /
                    //     class-loading / attribute-decode work that cannot by itself
                    //     occupy the main thread for 5 s; the only app frame is the
                    //     Activity's own `onCreate` lifecycle callback the framework
                    //     invoked, so the >5 s block is the one-time framework-driven
                    //     cold-start cost (class loading, resource decode, layout
                    //     inflation) on a low-end device, which the app cannot act on —
                    //     the same class as the bundled-library layout-inflation `<init>`
                    //     (34), Activity-onCreate constructor (42) and MaterialButton-
                    //     inflate (11) cold-start filters, sampled one frame EARLIER than
                    //     the view constructor, at the factory that creates it. A genuine
                    //     freeze keeps the main thread inside app business logic — a top
                    //     frame that is not a bundled-library `onCreateView` under that
                    //     chain (e.g. a lock, file I/O, or binder frame), an app frame
                    //     that is not an Activity class (e.g. adapter bind code), a
                    //     framework blocking primitive anywhere on the stack, or a
                    //     `Factory2.onCreateView` reached from app business logic rather
                    //     than a framework Activity cold-start launch — and is still
                    //     reported.
                    val isActivityColdStartFactoryInflateStall =
                        topFrame?.methodName == "onCreateView" &&
                        topFrame?.className?.let { className ->
                            PLATFORM_PREFIXES.none { className.startsWith(it) } &&
                                !className.startsWith(APP_PACKAGE)
                        } == true &&
                        // The factory is invoked by the framework LayoutInflater while it
                        // inflates the Activity's window/content layout (a per-tag view
                        // creation), not by app business logic.
                        mainStackTrace.any {
                            it.className == "android.view.LayoutInflater" &&
                            it.methodName == "createViewFromTag"
                        } &&
                        // The inflation is part of a framework-driven Activity cold-start
                        // launch (the Activity the framework is creating, not a dialog or
                        // a RecyclerView row the app inflates later).
                        mainStackTrace.any {
                            (it.className == "android.app.Activity" && it.methodName == "performCreate") ||
                            (it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnCreate") ||
                            (it.className == "android.app.ActivityThread" && it.methodName == "performLaunchActivity")
                        } &&
                        // The only app frames allowed are Activity lifecycle callbacks
                        // (the activity starting up and inflating its content view).
                        mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.let { appFrames ->
                            appFrames.isNotEmpty() && appFrames.all { it.className.endsWith("Activity") }
                        } &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of inside
                        // bounded one-time cold-start view-factory work.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 46. The main thread is sampled inside a HONOR/Huawei vendor
                    //     framework class initializer while the main looper dispatches a
                    //     framework message through the ROM's real-time-scheduling
                    //     factory — e.g. top frame `android.iawareperf.RtgSched.<clinit>`
                    //     (HONOR's "iaware" Real-Time Scheduling class loading for the
                    //     first time; its static initializer resolves the vendor's RT-sched
                    //     configuration, which can stall on a slow or busy HONOR device),
                    //     under `com.hihonor.common.HnFrameworkFactoryImpl.
                    //     getHwRtgSchedImpl` -> `android.common.HwFrameworkFactory.
                    //     getHwRtgSchedInstance`, reached from `android.app.
                    //     ActivityThread$H.handleMessage` (the main looper dispatching an
                    //     ActivityThread framework message) — reported from a HONOR
                    //     PTP-N49, SDK 36, app 1.7.7-GOOGLE. The currently executing
                    //     frame is the vendor ROM's own one-time class initializer (class
                    //     loading / vendor service resolution) that the app cannot act
                    //     on; the stack has zero `za.kilowatch.ultimatefilemanager`
                    //     frames, and the only non-platform frame is the vendor's own
                    //     `com.hihonor.*` factory (`com.hihonor.common` is injected by
                    //     the HONOR ROM and is not platform-prefixed, so the
                    //     pure-framework filter did not match). The `AnrWatchdogThread`
                    //     now treats a main-thread stack whose top frame is `<clinit>`
                    //     on an `android.iawareperf.*`/`com.hihonor.*` (HONOR/Huawei)
                    //     class, containing a `com.hihonor.*` frame, a
                    //     `getHwRtgSched*`/`HwFrameworkFactory` vendor factory frame and
                    //     an `ActivityThread$H.handleMessage` frame, with no app frames,
                    //     as a false positive and resets its heartbeat instead of writing
                    //     a report. Genuine freezes keep the main thread inside app
                    //     business logic — an app frame on the stack, or a top frame
                    //     that is not a HONOR/Huawei vendor `<clinit>` under that factory
                    //     chain (e.g. a lock, file I/O, or binder frame) — and are still
                    //     reported.
                    val isVendorRtgSchedClassInitStall =
                        topFrame?.methodName == "<clinit>" &&
                        topFrame?.className?.let { className ->
                            className.startsWith("android.iawareperf.") ||
                                className.startsWith("com.hihonor.")
                        } == true &&
                        // A HONOR/Huawei ROM class is on the stack (the only
                        // non-platform frame — injected by the HONOR ROM, not part of
                        // this app).
                        mainStackTrace.any { it.className.startsWith("com.hihonor.") } &&
                        // The vendor's real-time-scheduling factory chain that loads the
                        // RtgSched class on the main thread (the ROM's own factory, not
                        // app code).
                        mainStackTrace.any {
                            it.methodName.contains("getHwRtgSched") ||
                                it.className.startsWith("android.common.HwFrameworkFactory") ||
                                it.className.startsWith("com.hihonor.common.HnFrameworkFactoryImpl")
                        } &&
                        // The factory is invoked from the main looper dispatching an
                        // ActivityThread framework message (a framework-driven path the
                        // app cannot trigger).
                        mainStackTrace.any {
                            it.className.startsWith("android.app.ActivityThread\$H") &&
                                it.methodName == "handleMessage"
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 47. The main thread is sampled inside the framework's
                    //     window-transition inflation while the framework cold-starts an
                    //     Activity and installs its decor — e.g. top frame
                    //     `android.transition.TransitionSet.<init>` (the transition
                    //     object constructor) under `android.transition.TransitionInflater.
                    //     createTransitionFromXml`/`inflateTransition`, reached from
                    //     `com.android.internal.policy.PhoneWindow.getTransition` →
                    //     `installDecor` → `getDecorView`, called from the app Activity's
                    //     own `onCreate` (`StorageBrowserActivity.onCreate`, via the
                    //     AppCompat `setContentView` chain) under `Activity.performCreate`
                    //     → `Instrumentation.callActivityOnCreate` → `ActivityThread.
                    //     performLaunchActivity` — reported from a ZTE Blade A3 2020,
                    //     SDK 28, app 1.8.1-FOSS. The currently executing frame is the
                    //     framework parsing the window's transition XML and constructing
                    //     the Transition object graph — bounded, one-time cold-start work
                    //     (class loading, resource decode, object construction) that
                    //     cannot by itself occupy the main thread for 5 s; the only app
                    //     frame is the Activity's own `onCreate` lifecycle callback the
                    //     framework invoked, so the >5 s block is the one-time
                    //     framework-driven cold-start cost on a low-end device, which the
                    //     app cannot act on — the same class as the bundled-library
                    //     layout-inflation `<init>` (filter 34), Activity-onCreate
                    //     constructor (42) and view-factory (45) cold-start filters, but
                    //     sampled inside a PLATFORM `android.transition.*` class rather
                    //     than a bundled-library class. Platform classes would match the
                    //     pure-framework filter only when there are no app frames; here
                    //     the Activity's own `onCreate` is the single app frame, so the
                    //     new filter is needed. The `AnrWatchdogThread` now treats a
                    //     main-thread stack whose top frame is an `android.transition.*`
                    //     frame, with a `com.android.internal.policy.PhoneWindow`
                    //     decor-install frame (`installDecor`/`getDecorView`/`getTransition`),
                    //     an Activity cold-start launch frame (`Activity.performCreate`/
                    //     `Instrumentation.callActivityOnCreate`/`ActivityThread.
                    //     performLaunchActivity`), only Activity-class app frames, and no
                    //     framework blocking primitive anywhere on the stack, as a false
                    //     positive and resets its heartbeat instead of writing a report.
                    //     Genuine freezes keep the main thread inside app business logic —
                    //     a top frame that is not an `android.transition.*` frame under
                    //     that decor-install chain (e.g. a lock, file I/O, or binder
                    //     frame), an app frame that is not an Activity class (e.g. adapter
                    //     bind code), or transition inflation reached from app business
                    //     logic rather than a framework Activity cold-start launch — and
                    //     are still reported.
                    val isActivityColdStartTransitionInflateStall =
                        topFrame?.className?.startsWith("android.transition.") == true &&
                        // The transition inflation is part of the framework installing the
                        // Activity's decor (the window transition XML is read and parsed
                        // once when the decor is created during cold start), not app
                        // business logic.
                        mainStackTrace.any {
                            it.className.startsWith("com.android.internal.policy.PhoneWindow") &&
                                (it.methodName == "installDecor" || it.methodName == "getDecorView" || it.methodName == "getTransition")
                        } &&
                        // The decor install is part of a framework-driven Activity
                        // cold-start launch (the Activity the framework is creating, not a
                        // dialog or a RecyclerView row the app inflates later).
                        mainStackTrace.any {
                            (it.className == "android.app.Activity" && it.methodName == "performCreate") ||
                            (it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnCreate") ||
                            (it.className == "android.app.ActivityThread" && it.methodName == "performLaunchActivity")
                        } &&
                        // The only app frames allowed are Activity lifecycle callbacks
                        // (the activity starting up and installing its decor).
                        mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.let { appFrames ->
                            appFrames.isNotEmpty() && appFrames.all { it.className.endsWith("Activity") }
                        } &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of inside
                        // bounded one-time cold-start transition-inflation work.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 48. The main thread is sampled inside the app's per-button focus
                    //     styling while it handles a TV D-pad key event — top frame
                    //     `android.widget.TextView.setTextColor` (the framework's trivial
                    //     text-color setter: a field assignment plus a bounded `invalidate()`
                    //     when the color changes, µs-scale work that cannot by itself occupy
                    //     the main thread for 5 s), reached from an R8-obfuscated focus-change
                    //     listener (`jm6.onFocusChange` — the app's focus styling, e.g. the
                    //     focused button's text turns yellow), under the framework focus-gain
                    //     chain (`View.handleFocusGainInternal` → `TextView.onFocusChanged`/
                    //     `View.onFocusChanged`), reached from `requestFocus` called by an
                    //     R8-obfuscated key handler (`yl6.onKey`) during a D-pad key-event
                    //     dispatch (`ViewRootImpl$ViewPostImeInputStage.processKeyEvent` →
                    //     `dispatchKeyEvent`) — reported from an SDMC TV Smart 4K BOX, SDK 30,
                    //     app 1.8.0-GOOGLE. The sampled frame is bounded per-navigation focus
                    //     styling that runs on every D-pad focus move, and the main thread is
                    //     RUNNABLE, actively processing a freshly dispatched key event — a
                    //     thread parked inside a >5 s block cannot be doing that, so the
                    //     >5 s block is device-side slowness / CPU starvation on a low-end TV
                    //     (the report's own `DlnaSsdpListener`, `NanoHttpd Main Listener`,
                    //     `pool-2-thread-1` and `DefaultDispatcher-worker-*` threads are all
                    //     RUNNABLE, busy with DLNA/SSDP discovery and the HTTP file server,
                    //     starving the main thread) or a post-stall sample of the backlog the
                    //     main looper drains after a genuine stall. The `AnrWatchdogThread`
                    //     now treats a main-thread stack whose top frame is
                    //     `TextView.setTextColor`, reached from a non-platform `onFocusChange`
                    //     listener under the framework focus-gain chain
                    //     (`View.handleFocusGainInternal`/`onFocusChanged`) called from a
                    //     `requestFocus` reached through a key-event dispatch
                    //     (`dispatchKeyEvent`/`processKeyEvent`), with no framework blocking
                    //     primitive anywhere on the stack, as a false positive and resets its
                    //     heartbeat instead of writing a report. Genuine freezes keep the main
                    //     thread inside app business logic — a top frame that is not the
                    //     trivial `setTextColor` under that focus-gain chain (e.g. the
                    //     focus-change listener body executing blocking work, a lock, file I/O,
                    //     or binder frame), or a focus change not reached from a key-event
                    //     dispatch — and are still reported.
                    val isTextViewFocusSetTextColorStall =
                        topFrame?.className == "android.widget.TextView" &&
                        topFrame?.methodName == "setTextColor" &&
                        // The focus-change listener that set the color — a non-platform
                        // (R8-obfuscated app/library) frame implementing
                        // `View.OnFocusChangeListener` (the interface method name survives
                        // R8 obfuscation), e.g. `jm6.onFocusChange`.
                        mainStackTrace.any { frame ->
                            frame.methodName == "onFocusChange" &&
                            PLATFORM_PREFIXES.none { prefix -> frame.className.startsWith(prefix) }
                        } &&
                        // The framework focus-gain chain is invoking the listener (the app
                        // did not call the listener directly).
                        mainStackTrace.any { frame ->
                            (frame.className == "android.view.View" && frame.methodName == "onFocusChanged") ||
                            (frame.className == "android.widget.TextView" && frame.methodName == "onFocusChanged") ||
                            (frame.className == "android.view.View" && frame.methodName == "handleFocusGainInternal")
                        } &&
                        // The focus gain was requested programmatically via `requestFocus`.
                        mainStackTrace.any { frame ->
                            frame.className == "android.view.View" && frame.methodName == "requestFocus"
                        } &&
                        // The `requestFocus` came from a TV D-pad key-event dispatch, not app
                        // business logic calling `requestFocus` directly.
                        mainStackTrace.any { frame ->
                            frame.methodName == "dispatchKeyEvent" ||
                            (frame.className.startsWith("android.view.ViewRootImpl") && frame.methodName == "processKeyEvent")
                        } &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in bounded
                        // per-focus styling work.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 49. The main thread is parked inside the runtime's native-allocation
                    //     registry notification while a click-triggered layout inflation
                    //     builds a MaterialButton's ripple background drawable — e.g. top
                    //     frame `dalvik.system.VMRuntime.notifyNativeAllocationsInternal`
                    //     (a native method ART calls from `VMRuntime.notifyNativeAllocation`
                    //     when the count of registered native allocations since the last GC
                    //     crosses its threshold) under
                    //     `libcore.util.NativeAllocationRegistry.registerNativeAllocation`,
                    //     reached from `android.graphics.Path.<init>` (the Path object a
                    //     button's ripple/inset background drawable allocates while it is
                    //     being constructed) under the `LayerDrawable`/`InsetDrawable`/
                    //     `RippleDrawable` background-construction chain, under
                    //     `View.setBackgroundDrawable` → `com.google.android.material.button.
                    //     MaterialButton.setInternalBackground` → `MaterialButton.<init>`,
                    //     reached from the bundled view factory
                    //     `com.google.android.material.theme.MaterialComponentsViewInflater`
                    //     during a `LayoutInflater` inflation
                    //     (`createViewFromTag`/`inflate`) that an app click listener
                    //     triggered (`View.performClick`) — reported from a vivo I2219,
                    //     SDK 36, app 1.8.2-FOSS, the same device and session family as
                    //     filter 43, sampled at a button-background construction instead of
                    //     a text-layout Paint. `notifyNativeAllocationsInternal` is the
                    //     runtime's bookkeeping for the *global* native-allocation counter,
                    //     and it blocks when the heap is under pressure from concurrent
                    //     native allocations — in this report a dozen
                    //     `DefaultDispatcher-worker-*` threads are simultaneously inside the
                    //     SAME native method doing `Bitmap.createBitmap` while Coil decodes
                    //     AVIF/HEIF images (`com.radzivon.bartoshyk.avif.coder.HeifCoder.
                    //     decodeSampled`) — so the >5 s block is a runtime/GC-side allocator
                    //     stall the app cannot act on, and the main thread's own work is the
                    //     µs-scale allocation of a button-background Path, not app business
                    //     logic. This is the MaterialButton-inflation variant of filter 43
                    //     (the `notifyNativeAllocationsInternal`-top RecyclerView text-layout
                    //     report), sampled while the framework inflates a button background
                    //     instead of measuring text. The `AnrWatchdogThread` now treats a
                    //     main-thread stack whose top frame is
                    //     `VMRuntime.notifyNativeAllocationsInternal` (or the Java
                    //     `notifyNativeAllocation` immediately below it), with a
                    //     `NativeAllocationRegistry.registerNativeAllocation` frame, an
                    //     `android.graphics.Path.<init>` frame reached from an
                    //     `android.graphics.drawable.RippleDrawable`/`LayerDrawable` button-
                    //     background construction chain, a `com.google.android.material.
                    //     button.MaterialButton` frame (`<init>`/`setInternalBackground`)
                    //     reached from a `MaterialComponentsViewInflater` frame during a
                    //     `LayoutInflater` inflation, and no framework blocking primitive
                    //     anywhere on the stack, as a false positive and resets its
                    //     heartbeat instead of writing a report. Genuine freezes keep the
                    //     main thread parked inside a blocking primitive (a lock,
                    //     file/network/database I/O or binder frame), or reach the registry
                    //     notification from app business logic that is NOT a
                    //     Path-allocating MaterialButton background construction under the
                    //     Material view factory (e.g. the main thread itself allocating a
                    //     large Bitmap, which surfaces as `Bitmap.createBitmap` below the
                    //     registry frame), and are still reported.
                    val isNativeAllocationRegistryButtonInflateStall =
                        topFrame?.className == "dalvik.system.VMRuntime" &&
                        (topFrame?.methodName == "notifyNativeAllocationsInternal" ||
                         topFrame?.methodName == "notifyNativeAllocation") &&
                        mainStackTrace.any {
                            it.className == "libcore.util.NativeAllocationRegistry" &&
                                it.methodName == "registerNativeAllocation"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.graphics.Path" && it.methodName == "<init>"
                        } &&
                        // The Path is being allocated to build a button's ripple/inset
                        // background drawable (the MaterialButton background-construction
                        // chain), not to measure text.
                        mainStackTrace.any { it.className == "android.graphics.drawable.RippleDrawable" } &&
                        mainStackTrace.any {
                            it.className == "com.google.android.material.button.MaterialButton" &&
                            (it.methodName == "<init>" || it.methodName == "setInternalBackground")
                        } &&
                        // The button is created by the bundled view factory during layout
                        // inflation (not app business logic constructing a button directly).
                        mainStackTrace.any {
                            it.className == "com.google.android.material.theme.MaterialComponentsViewInflater"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.LayoutInflater" &&
                            (it.methodName == "createViewFromTag" || it.methodName == "inflate")
                        } &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in the
                        // runtime's native-allocation registry notification.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 50. The main thread is blocked inside a synchronous binder call made
                    //     by a bundled Google Play module Handler message — the Firebase
                    //     Analytics / Google Analytics Measurement dynamite module
                    //     (`com.google.android.gms.dynamite_measurementdynamite`, whose
                    //     classes are R8-obfuscated to short names such as `m7.*` inside
                    //     the dynamically loaded module) — e.g. `Handler.dispatchMessage`
                    //     -> `m7.el.handleMessage` (the Measurement module's own
                    //     main-looper Handler receiving one of its messages) ->
                    //     `m7.ei.c` -> `m7.er.b` -> `m7.ep.a` -> `m7.es.m` ->
                    //     `BinderProxy.transact` -> `transactNative` (top frame) —
                    //     reported from a Xiaomi MiTV-AFMU0, SDK 34, app 1.8.3-GOOGLE.
                    //     The >5 s block is the Google Play Services process's response
                    //     latency to the Measurement module's synchronous binder
                    //     transaction, which the app cannot act on. The stack has zero
                    //     `za.kilowatch.ultimatefilemanager` frames — the binder call is
                    //     dispatched by the module's OWN non-platform Handler message, not
                    //     app business logic. The module's obfuscated `m7.*` class names
                    //     are not platform-prefixed, so `isPureFrameworkStack` is false
                    //     even though the wait is the same system-side class; this is the
                    //     binder-round-trip counterpart of the already-filtered GMS
                    //     Measurement `Thread.<init>` construction shape (filter 27). The
                    //     `AnrWatchdogThread` now treats a main-thread stack whose top
                    //     frame is `BinderProxy.transact`/`transactNative`, whose
                    //     `Handler.dispatchMessage` frame's direct caller is a non-platform
                    //     `handleMessage` (a bundled-library / Google Play module Handler),
                    //     with no app frames anywhere, as a false positive and resets its
                    //     heartbeat instead of writing a report. Genuine freezes keep the
                    //     main thread inside app business logic — an app frame anywhere on
                    //     the stack, a binder call dispatched by a framework or app
                    //     Handler (whose `handleMessage` is platform- or app-prefixed), or
                    //     a binder call not reached from a `Handler.dispatchMessage` at all
                    //     — and are still reported.
                    val isLibraryHandlerBinderStall =
                        topFrame?.className == "android.os.BinderProxy" &&
                        (topFrame?.methodName == "transact" || topFrame?.methodName == "transactNative") &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        mainStackTrace.withIndex().any { (i, frame) ->
                            frame.className == "android.os.Handler" && frame.methodName == "dispatchMessage" &&
                            mainStackTrace.getOrNull(i - 1)?.let { handler ->
                                handler.methodName == "handleMessage" &&
                                PLATFORM_PREFIXES.none { handler.className.startsWith(it) }
                            } == true
                        }

                    // 51. The main thread is sampled reading a compiled XML drawable
                    //     asset from the APK while a main-looper Runnable inflates a
                    //     layout whose plain framework view constructor loads its
                    //     background drawable — e.g. top frame
                    //     `android.content.res.AssetManager.nativeOpenXmlAsset` (the
                    //     native compiled-XML asset open), under `openXmlBlockAsset` →
                    //     `ResourcesImpl.loadXmlResourceParser` → `loadXmlDrawable` →
                    //     `loadDrawableForCookie` → `loadDrawable` →
                    //     `Resources.loadDrawable`, reached from
                    //     `TypedArray.getDrawableForDensity`/`getDrawable` (the view
                    //     constructor reading its `background` attribute) under
                    //     `android.view.View.<init>` → `ViewGroup.<init>` →
                    //     `android.widget.FrameLayout.<init>`, created via the
                    //     framework `LayoutInflater` (`createView`/`createViewFromTag`/
                    //     `rInflate`/`inflate`), invoked from an R8-obfuscated
                    //     non-platform `run()` (`so3.run`, a Runnable dispatched to the
                    //     main looper) sitting directly on `android.os.Handler.
                    //     handleCallback` → `dispatchMessage` → `Looper.loopOnce` →
                    //     `ActivityThread.main` — reported from a SkyworthDigital UHD
                    //     Google TV STB, SDK 34, app 1.8.1-GOOGLE. This is the
                    //     main-looper-Runnable layout-inflation counterpart of the
                    //     already-filtered RecyclerView-checkbox row-inflation read
                    //     (filter 40): instead of `Resources.getXml` reached from an
                    //     `AppCompatCheckBox.<init>` under a `RecyclerView.onLayout`
                    //     frame-draw traversal, the read here is a `loadXmlDrawable`
                    //     parse of a small compiled XML drawable (a plain FrameLayout's
                    //     themed background) reached from a `TypedArray.getDrawable`
                    //     in a framework view constructor, under a `LayoutInflater`
                    //     inflation the app posted to the main looper as a Runnable.
                    //     The work is a single bounded native asset read of a small
                    //     compiled XML drawable that a view constructor runs while the
                    //     framework inflates the layout — it cannot by itself occupy
                    //     the main thread for 5 s, and the main looper is demonstrably
                    //     processing a freshly dispatched message (`Handler.handleCallback`
                    //     directly below the Runnable's `run()`), which a thread parked
                    //     inside a >5 s block cannot do, so the >5 s block is
                    //     device-side slowness / CPU starvation on the low-end TV (the
                    //     report's own `DlnaSsdpListener`, `NanoHttpd Main Listener`,
                    //     `sshd-SshServer`, `DefaultDispatcher-worker-*` and
                    //     `arch_disk_io_*` threads are all RUNNABLE) or a post-stall
                    //     sample of the backlog the main looper drains after a genuine
                    //     stall. The `AnrWatchdogThread` now treats a main-thread stack
                    //     whose top frame is `AssetManager.nativeOpenXmlAsset`/
                    //     `openXmlBlockAsset`, with a `ResourcesImpl.loadXmlDrawable`
                    //     frame, a `TypedArray.getDrawable`/`getDrawableForDensity`
                    //     frame, a `View.<init>`/`ViewGroup.<init>`/`FrameLayout.<init>`
                    //     view-construction frame, a `LayoutInflater` frame, a
                    //     non-platform `run()` sitting directly on `Handler.handleCallback`,
                    //     and no framework blocking primitive anywhere on the stack, as a
                    //     false positive and resets its heartbeat instead of writing a
                    //     report. Genuine freezes keep the main thread parked inside a
                    //     blocking primitive (a lock, file/network/database I/O, or
                    //     binder frame), reach the asset read from a bitmap-decode path
                    //     (`ResourcesImpl.loadBitmapDrawable`/`BitmapFactory`/`Bitmap.
                    //     createBitmap` — heavy decoding, not a bounded XML parse), or
                    //     inflate from a frame-draw traversal rather than a main-looper
                    //     Runnable (the RecyclerView/Choreographer shape, filter 40) —
                    //     and are still reported.
                    val isHandlerInflateXmlDrawableStall =
                        topFrame?.className == "android.content.res.AssetManager" &&
                        (topFrame?.methodName == "nativeOpenXmlAsset" || topFrame?.methodName == "openXmlBlockAsset") &&
                        // The read is a compiled-XML drawable parse (bounded), NOT a
                        // bitmap decode — a genuine freeze that reaches the read via
                        // `loadBitmapDrawable`/`BitmapFactory`/`Bitmap.createBitmap`
                        // would not have this frame.
                        mainStackTrace.any {
                            it.className == "android.content.res.ResourcesImpl" && it.methodName == "loadXmlDrawable"
                        } &&
                        // The drawable is being read from the view's styleable attributes
                        // (the `background` attribute) while a framework view constructor
                        // builds the view.
                        mainStackTrace.any {
                            it.className == "android.content.res.TypedArray" &&
                            (it.methodName == "getDrawableForDensity" || it.methodName == "getDrawable")
                        } &&
                        mainStackTrace.any {
                            (it.className == "android.view.View" ||
                             it.className == "android.view.ViewGroup" ||
                             it.className == "android.widget.FrameLayout") && it.methodName == "<init>"
                        } &&
                        // The view is being created by the framework LayoutInflater during
                        // layout inflation.
                        mainStackTrace.any {
                            it.className == "android.view.LayoutInflater" &&
                            (it.methodName == "createView" || it.methodName == "createViewFromTag" ||
                             it.methodName == "rInflate" || it.methodName == "inflate")
                        } &&
                        // The inflation is dispatched by a main-looper Runnable — a
                        // non-platform (R8-obfuscated) `run()` sitting directly on
                        // `Handler.handleCallback`.
                        mainStackTrace.withIndex().any { (i, frame) ->
                            frame.methodName == "run" &&
                            PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
                            mainStackTrace.getOrNull(i + 1)?.let { next ->
                                next.className == "android.os.Handler" && next.methodName == "handleCallback"
                            } == true
                        } &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in a
                        // bounded per-layout asset read.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 52. The main thread is sampled at the ENTRY of a one-time static
                    //     class initializer (`<clinit>`) while the framework dispatches
                    //     window insets during a normal frame-draw traversal — e.g. top
                    //     frame `jv9.<clinit>` (the static-init of an R8-obfuscated
                    //     non-platform, non-app class), reached from
                    //     `kn9.onApplyWindowInsets` (the app/bundled-library
                    //     edge-to-edge insets listener, also R8-obfuscated — the app
                    //     registers it on its views to apply edge-to-edge window
                    //     insets) under the framework insets-dispatch chain
                    //     (`android.view.View.dispatchApplyWindowInsets` →
                    //     `ViewGroup.dispatchApplyWindowInsets`/
                    //     `ViewGroup.newDispatchApplyWindowInsets` →
                    //     `ViewRootImpl.dispatchApplyInsets`), under
                    //     `ViewRootImpl.performTraversals` reached from a freshly
                    //     dispatched vsync frame callback (`Choreographer.doFrame` →
                    //     `Choreographer$FrameDisplayEventReceiver.run` →
                    //     `android.os.Handler.handleCallback`) — reported from an onn.
                    //     Streaming Device 4K pro, SDK 34, app 1.8.1-GOOGLE. The
                    //     currently executing frame is the entry of a static class
                    //     initializer — bounded one-time class-loading / static-field-init
                    //     work that cannot by itself occupy the main thread for 5 s, and
                    //     the main looper is demonstrably processing a freshly dispatched
                    //     vsync frame callback at sample time, which a thread parked
                    //     inside a >5 s block cannot do — so the >5 s block is
                    //     device-side slowness / CPU starvation on the low-end streaming
                    //     device (the report's own `DlnaSsdpListener`, `NanoHttpd Main
                    //     Listener`, `pool-2-thread-1`, `p96 www.kilowatch.co.za` and
                    //     `queued-work-looper` threads are all RUNNABLE, busy with
                    //     DLNA/SSDP discovery, the HTTP file server, a socket read to the
                    //     Kilowatch server and a slow `SharedPreferencesImpl.writeToFile`
                    //     disk sync, starving the main thread) or a post-stall sample of
                    //     the backlog the main looper drains after a genuine stall. This
                    //     is the static-class-initializer counterpart of the cold-start
                    //     `<init>` filters (34/42/45/47), but sampled at a class init
                    //     (`<clinit>`) inside an insets-dispatch frame traversal rather
                    //     than a constructor during an Activity cold-start launch — none
                    //     of those filters match because there is no `Activity.performCreate`/
                    //     `LayoutInflater` cold-start frame here. The `AnrWatchdogThread`
                    //     now treats a main-thread stack whose top frame is `<clinit>` on
                    //     a non-platform, non-app class, with a non-platform
                    //     `onApplyWindowInsets` frame, a framework insets-dispatch frame,
                    //     a frame-draw traversal frame (`ViewRootImpl.performTraversals`/
                    //     `doTraversal`/`performLayout`), a `Choreographer.doFrame` frame,
                    //     a `Handler.handleCallback` frame, and no framework blocking
                    //     primitive anywhere on the stack, as a false positive and resets
                    //     its heartbeat instead of writing a report. Genuine freezes keep
                    //     the main thread parked inside a blocking primitive (a lock,
                    //     file/network/database I/O or binder frame), run the static
                    //     initializer's body doing blocking work (which surfaces the
                    //     blocking frame BELOW `<clinit>` rather than `<clinit>` itself
                    //     at top), run a non-obfuscated app class's `<clinit>` (whose
                    //     class name starts with the app package), or reach the class
                    //     init from app business logic rather than a framework
                    //     insets-dispatch within a frame-draw traversal — and are still
                    //     reported.
                    val isInsetsDispatchClassInitStall =
                        topFrame?.methodName == "<clinit>" &&
                        topFrame?.className?.let { c ->
                            PLATFORM_PREFIXES.none { c.startsWith(it) } && !c.startsWith(APP_PACKAGE)
                        } == true &&
                        // The class init is triggered by an insets listener the app or a
                        // bundled library registered on a view (edge-to-edge handling),
                        // not by app business logic.
                        mainStackTrace.any {
                            it.methodName == "onApplyWindowInsets" &&
                            PLATFORM_PREFIXES.none { prefix -> it.className.startsWith(prefix) }
                        } &&
                        // The listener is dispatched from the framework insets dispatch.
                        mainStackTrace.any {
                            it.methodName == "dispatchApplyWindowInsets" ||
                            it.methodName == "newDispatchApplyWindowInsets" ||
                            it.methodName == "dispatchApplyInsets"
                        } &&
                        // ... which runs inside a normal frame-draw traversal of a freshly
                        // dispatched vsync frame callback.
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performTraversals" ||
                             it.methodName == "doTraversal" ||
                             it.methodName == "performLayout")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.os.Handler" && it.methodName == "handleCallback"
                        } &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in a
                        // bounded static class initializer at its entry.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 53. The main thread is parked inside the runtime's native-allocation
                    //     registry notification while a frame-draw traversal draws a
                    //     VectorDrawable in an ImageView inside a RecyclerView — e.g. top
                    //     frame `dalvik.system.VMRuntime.registerNativeAllocation` (the
                    //     native method ART runs when a native allocation is registered
                    //     with the runtime; when the count of registered native
                    //     allocations since the last GC crosses its threshold it performs
                    //     the same allocator bookkeeping as the `notifyNativeAllocationsInternal`
                    //     top frame of filters 43/49), reached from
                    //     `android.graphics.drawable.VectorDrawable.draw` (the
                    //     VectorDrawable registering the native allocation for its path
                    //     renderer while it draws — the R8 build inlines the
                    //     `libcore.util.NativeAllocationRegistry.registerNativeAllocation`
                    //     call, so there is no explicit registry frame) under
                    //     `android.widget.ImageView.onDraw` under the framework draw chain
                    //     (`View.draw`/`ViewGroup.drawChild`/`dispatchDraw`) into
                    //     `androidx.recyclerview.widget.RecyclerView.draw`/`drawChild`,
                    //     reached from a frame-draw traversal (`ThreadedRenderer.draw` →
                    //     `ViewRootImpl.performDraw` → `performTraversals` →
                    //     `Choreographer.doFrame`) — reported from a vivo I2219, SDK 36,
                    //     app 1.8.6-FOSS, the same device and session family as filters
                    //     43 and 49. `registerNativeAllocation` blocks when the heap is
                    //     under pressure from concurrent native allocations — in this
                    //     report two dozen `DefaultDispatcher-worker-*` threads are
                    //     simultaneously inside `com.radzivon.bartoshyk.avif.coder.
                    //     HeifCoder.decodeSampled` doing `Bitmap.createBitmap`/
                    //     `Bitmap.nativeCreate` while Coil decodes AVIF/HEIF images —
                    //     so the >5 s block is a runtime/GC-side allocator stall the app
                    //     cannot act on, and the main thread's own work is the µs-scale
                    //     registration of a vector drawable's native path renderer during
                    //     a normal frame draw, not app business logic. This is the
                    //     VectorDrawable-draw variant of the native-allocation-registry
                    //     filters (43 text-layout Paint, 49 MaterialButton Path), sampled
                    //     at the `registerNativeAllocation` entry instead of inside the
                    //     `notifyNativeAllocationsInternal` bookkeeping. The
                    //     `AnrWatchdogThread` now treats a main-thread stack whose top
                    //     frame is `VMRuntime.registerNativeAllocation` (or
                    //     `notifyNativeAllocationsInternal`/`notifyNativeAllocation`, for
                    //     a future sample of the same shape at the bookkeeping frame),
                    //     with a `VectorDrawable.draw` frame reached from an
                    //     `ImageView.onDraw` under a `RecyclerView` draw and a frame-draw
                    //     dispatch (`ThreadedRenderer.draw`/`ViewRootImpl.performDraw`/
                    //     `performTraversals`/`performLayout`/`Choreographer.doFrame`),
                    //     and no framework blocking primitive anywhere on the stack, as a
                    //     false positive and resets its heartbeat instead of writing a
                    //     report. Genuine freezes keep the main thread parked inside a
                    //     blocking primitive (a lock, file/network/database I/O or binder
                    //     frame), or reach the native-allocation registration from app
                    //     business logic that is NOT a VectorDrawable draw inside a
                    //     RecyclerView frame-draw traversal (e.g. the main thread itself
                    //     allocating a large Bitmap, which surfaces as
                    //     `Bitmap.createBitmap` below the registration frame, or a vector
                    //     drawable drawn in a custom View's `onDraw` rather than an
                    //     ImageView inside a RecyclerView), and are still reported.
                    val isVectorDrawableNativeAllocationDrawStall =
                        topFrame?.className == "dalvik.system.VMRuntime" &&
                        (topFrame?.methodName == "registerNativeAllocation" ||
                         topFrame?.methodName == "notifyNativeAllocationsInternal" ||
                         topFrame?.methodName == "notifyNativeAllocation") &&
                        // The allocation is being registered while a VectorDrawable draws
                        // its native path renderer — the bounded per-frame draw of a
                        // vector icon.
                        mainStackTrace.any {
                            it.className == "android.graphics.drawable.VectorDrawable" && it.methodName == "draw"
                        } &&
                        // The VectorDrawable is being drawn inside an ImageView (an icon
                        // in a row), not a custom View's onDraw.
                        mainStackTrace.any {
                            it.className == "android.widget.ImageView" && it.methodName == "onDraw"
                        } &&
                        // The ImageView is inside a RecyclerView being drawn during the
                        // frame.
                        mainStackTrace.any { it.className.startsWith("androidx.recyclerview.widget.") } &&
                        // Reached from a normal frame-draw traversal (ThreadedRenderer
                        // draw / ViewRootImpl performDraw / performTraversals /
                        // performLayout / Choreographer.doFrame).
                        (mainStackTrace.any {
                            it.className == "android.view.ThreadedRenderer" && it.methodName == "draw"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performDraw" || it.methodName == "performTraversals" ||
                             it.methodName == "performLayout")
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        }) &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in the
                        // runtime's native-allocation registry notification while drawing
                        // a vector icon.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 54. The main thread is sampled while the framework dispatches a
                    //     memory-trim event (TRIM_MEMORY_*) on the main thread to the
                    //     Application's registered ComponentCallbacks2 — e.g. top frame
                    //     `sh.onTrimMemory` (an R8-obfuscated non-platform, non-app class —
                    //     a ComponentCallbacks2 a bundled library registered on the
                    //     Application, e.g. a memory-cache trim), under
                    //     `ComponentCallbacksController.dispatchTrimMemory` (the framework
                    //     iterating the registered callbacks) → `android.app.Application.
                    //     onTrimMemory` → `za.kilowatch.ultimatefilemanager.UfmApplication.
                    //     onTrimMemory` (the app's override calling super first) →
                    //     `android.app.ActivityThread.handleTrimMemory`, reached from a
                    //     freshly dispatched Choreographer frame callback (`Choreographer.
                    //     doFrame` → `Choreographer$CallbackRecord.run` → a pooled lambda
                    //     on `ActivityThread$ApplicationThread`) under `Handler.
                    //     handleCallback` — reported from a Xiaomi 24117RN76G, SDK 36,
                    //     app 1.8.6-FOSS. The sampled work is the framework's bounded
                    //     dispatch of the trim event to a registered callback (memory-cache
                    //     trim bookkeeping — µs/ms-scale work that cannot by itself occupy
                    //     the main thread for 5 s), the main thread is RUNNABLE and
                    //     demonstrably processing a freshly dispatched Choreographer frame
                    //     callback at sample time (which a thread parked inside a >5 s
                    //     block cannot do), and there is no framework blocking primitive
                    //     (lock, file/network/database I/O, binder, wait) anywhere on the
                    //     stack — so the >5 s block is device-side memory pressure / CPU
                    //     starvation on the phone or a post-stall sample, not app business
                    //     logic. The app's own TRIM_MEMORY_COMPLETE cleanup already
                    //     offloads its blocking SMB-session/HTTP-server teardown to a
                    //     background daemon thread (the synchronous version previously
                    //     froze the UI on low-end boxes and tripped the watchdog), so this
                    //     sample is purely the framework's callback dispatch, not the
                    //     app's cleanup. The `AnrWatchdogThread` now treats a main-thread
                    //     stack whose top frame is `onTrimMemory` on a non-platform,
                    //     non-app class, with a
                    //     `ComponentCallbacksController.dispatchTrimMemory` frame, an
                    //     `android.app.Application.onTrimMemory` frame and an
                    //     `ActivityThread.handleTrimMemory` frame, reached from a
                    //     `Choreographer.doFrame`/`Handler.handleCallback` dispatch, and
                    //     no framework blocking primitive anywhere on the stack, as a
                    //     false positive and resets its heartbeat instead of writing a
                    //     report. Genuine freezes keep the main thread parked inside a
                    //     blocking primitive (a lock, file/network/database I/O or binder
                    //     frame), run the app's own `onTrimMemory` body doing blocking
                    //     work after `super.onTrimMemory()` returns (which surfaces the
                    //     blocking frame below `UfmApplication.onTrimMemory` rather than
                    //     a registered callback's `onTrimMemory` at top), or reach the
                    //     trim dispatch from a path carrying a blocking primitive — and
                    //     are still reported.
                    val isTrimMemoryDispatchStall =
                        topFrame?.methodName == "onTrimMemory" &&
                        topFrame?.className?.let { c ->
                            PLATFORM_PREFIXES.none { c.startsWith(it) } && !c.startsWith(APP_PACKAGE)
                        } == true &&
                        // The framework is dispatching the trim event to a registered
                        // component callback (not app business logic invoking
                        // onTrimMemory).
                        mainStackTrace.any {
                            it.className == "android.content.ComponentCallbacksController" &&
                            it.methodName == "dispatchTrimMemory"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.app.Application" && it.methodName == "onTrimMemory"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.app.ActivityThread" && it.methodName == "handleTrimMemory"
                        } &&
                        // The framework delivered the trim event via a freshly dispatched
                        // Choreographer frame callback / main-Handler message — a thread
                        // parked inside a >5 s block cannot be processing a fresh dispatch
                        // at sample time.
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.os.Handler" && it.methodName == "handleCallback"
                        }) &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in the
                        // framework's bounded trim-memory callback dispatch.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 55. The main thread is sampled inside the framework's per-glyph
                    //     text-advance measurement while the Text Viewer measures its
                    //     wrap-content content EditText during a normal window-measure
                    //     pass — top frame `android.graphics.Paint.
                    //     nGetRunCharacterAdvance`/`getRunCharacterAdvance` (the native
                    //     per-character advance computation, the innermost frame of the
                    //     framework's text measurement) under `TextLine.getRunAdvance`/
                    //     `handleText`/`handleRun`/`measureRun`/`measure`/`metrics` ->
                    //     `Layout.getLineExtent`/`getLineMax` -> `TextView.desired` ->
                    //     `TextView.onMeasure`, measuring the content EditText
                    //     (`activity_text_viewer.xml` / `activity_text_viewer_tv.xml`:
                    //     ScrollView -> HorizontalScrollView -> LinearLayout ->
                    //     EditText, `wrap_content` width), reached from a frame-draw
                    //     traversal measure pass (`Choreographer.doFrame` ->
                    //     `ViewRootImpl.doTraversal` -> `performTraversals` ->
                    //     `measureHierarchy` -> `performMeasure`) — reported from a
                    //     Hisilicon SMART_TV, SDK 34, app 1.8.6-GOOGLE. The text being
                    //     measured is app-bounded: the Text Viewer paginates at 16 KB
                    //     per page (`PAGE_BYTE_SIZE`) and caps edit mode at 128 KB
                    //     (`EDIT_MAX_BYTES`), so a single page's glyph measurement is
                    //     bounded work that cannot by itself occupy the main thread for
                    //     5 s; the main thread is RUNNABLE (a thread parked inside a
                    //     >5 s block cannot be processing a fresh vsync frame at sample
                    //     time), and the stack has zero
                    //     `za.kilowatch.ultimatefilemanager` frames — the only
                    //     non-platform frame is the bundled-library
                    //     `androidx.appcompat.widget.ContentFrameLayout` in the window
                    //     decor chain, which breaks `isPureFrameworkStack`. The >5 s
                    //     block is device-side slowness / CPU starvation on the low-end
                    //     TV (the report's own `DlnaSsdpListener`, `NanoHttpd Main
                    //     Listener`, `pool-2-thread-1` and `DefaultDispatcher-worker-*`
                    //     threads are all RUNNABLE, busy with DLNA/SSDP discovery and
                    //     the HTTP file server, starving the main thread) or a
                    //     post-stall sample. None of the existing text-layout filters
                    //     match: `isRecyclerViewTextLayoutStall` (33) requires a
                    //     RecyclerView frame, `isNativeAllocationRegistryTextLayoutStall`
                    //     (43) requires the `VMRuntime.notifyNativeAllocationsInternal`
                    //     top frame, `isTextMeasureSpanQueryStall` (25) requires a
                    //     `SpannableStringBuilder` top frame, and
                    //     `isTextMeasurementDuringInputStall` (18) requires the IME
                    //     `BaseInputConnection.replaceText` path. The
                    //     `AnrWatchdogThread` now treats a main-thread stack whose top
                    //     frame is `Paint.getRunCharacterAdvance`/`nGetRunCharacterAdvance`,
                    //     with a `TextLine` measurement frame, a `TextView.onMeasure`
                    //     frame, a `HorizontalScrollView` frame and a `ScrollView` frame
                    //     (the Text Viewer's wrap-content-in-horizontal-scroll layout),
                    //     reached from a frame-draw traversal (`Choreographer.doFrame`/
                    //     `ViewRootImpl.performMeasure`/`measureHierarchy`/
                    //     `performTraversals`), with no
                    //     `za.kilowatch.ultimatefilemanager` frames and no framework
                    //     blocking primitive anywhere on the stack, as a false positive
                    //     and resets its heartbeat instead of writing a report. Genuine
                    //     freezes keep the main thread inside app business logic — an app
                    //     frame on the stack (e.g. a main-thread `setText` of an
                    //     unbounded document, or a custom view measuring heavy text), a
                    //     top frame that is not the per-glyph advance under the
                    //     TextLine/`TextView.onMeasure` measure chain, a text
                    //     measurement NOT reached from a ScrollView/HorizontalScrollView
                    //     frame-draw traversal (e.g. a RecyclerView row or a
                    //     non-Text-Viewer screen), or a blocking primitive (a lock,
                    //     file/network/database I/O or binder frame) — and are still
                    //     reported.
                    val isTextMeasureWrapContentStall =
                        topFrame?.className == "android.graphics.Paint" &&
                        (topFrame?.methodName == "getRunCharacterAdvance" ||
                         topFrame?.methodName == "nGetRunCharacterAdvance") &&
                        // The framework's per-glyph text measurement chain inside the
                        // TextLine measure path (walks every glyph of the measured line).
                        mainStackTrace.any {
                            it.className == "android.text.TextLine" &&
                            (it.methodName == "getRunAdvance" ||
                             it.methodName == "handleText" ||
                             it.methodName == "handleRun" ||
                             it.methodName == "measureRun" ||
                             it.methodName == "measure" ||
                             it.methodName == "metrics")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.widget.TextView" && it.methodName == "onMeasure"
                        } &&
                        // The Text Viewer's wrap-content-in-horizontal-scroll layout:
                        // a TextView with wrap_content width inside a HorizontalScrollView
                        // inside a ScrollView, whose onMeasure must measure the full
                        // (app-bounded, 16 KB page) text width.
                        mainStackTrace.any { it.className == "android.widget.HorizontalScrollView" } &&
                        mainStackTrace.any { it.className == "android.widget.ScrollView" } &&
                        // Reached from a frame-draw traversal measure pass — a thread
                        // parked inside a >5 s block cannot be processing a fresh vsync
                        // frame at sample time.
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performMeasure" ||
                             it.methodName == "measureHierarchy" ||
                             it.methodName == "performTraversals")
                        }) &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        // No framework blocking primitive anywhere on the stack — a
                        // genuine freeze parks the main thread in one of these instead
                        // of in the framework's bounded text measurement.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 56. The main thread is sampled at the construction of a
                    //     `java.util.concurrent.LinkedBlockingQueue` while a freshly
                    //     dispatched main-looper Runnable starts running — top frame
                    //     `java.util.concurrent.LinkedBlockingQueue.<init>` (the bounded
                    //     constructor that sets the queue's capacity fields and allocates
                    //     its sentinel head Node — the no-arg constructor at line 245
                    //     delegates to the `int capacity` constructor at line 255, so the
                    //     sample can carry one or two `<init>` frames), under `cw.run` (an
                    //     R8-obfuscated non-platform Runnable) sitting directly on
                    //     `android.os.Handler.handleCallback` → `dispatchMessage` →
                    //     `Looper.loopOnce` → `Looper.loop` → `ActivityThread.main`,
                    //     thread state RUNNABLE — reported from a Xiaomi 23053RN02Y,
                    //     SDK 35, app 1.8.0-GOOGLE. A `LinkedBlockingQueue.<init>` is a
                    //     µs-scale bounded object allocation that cannot by itself occupy
                    //     the main thread for 5 s, and the main looper is demonstrably
                    //     processing a freshly dispatched message at sample time
                    //     (`Handler.handleCallback` directly below the Runnable's
                    //     `run()`), which a thread parked inside a >5 s block cannot do —
                    //     so the >5 s block is device-side slowness / CPU starvation on
                    //     the phone (the report's own `DlnaSsdpListener`, `NanoHttpd Main
                    //     Listener`, `DefaultDispatcher-worker-*` and HTTP-server threads
                    //     are all RUNNABLE, busy with DLNA/SSDP discovery and the HTTP
                    //     file server, starving the main thread) or a post-stall sample
                    //     of the backlog the main looper drains after a genuine stall.
                    //     The sampled frame is a PLATFORM `java.*` class, so
                    //     `isFreshRunBodyEntryStall` (filter 37, which requires a
                    //     non-platform top frame) does not match; and the obfuscated
                    //     `run()` is not platform-prefixed, so `isPureFrameworkStack`
                    //     does not match either. The `AnrWatchdogThread` now treats a
                    //     main-thread stack whose top frame is `LinkedBlockingQueue.
                    //     <init>`, whose `run()` is a non-platform method sitting
                    //     directly on `Handler.handleCallback`, with no
                    //     `Handler.postDelayed` frame (the watchdog-heartbeat re-post
                    //     shape, already handled by `tickerJustRan`) and no framework
                    //     blocking primitive anywhere on the stack, as a false positive
                    //     and resets its heartbeat instead of writing a report. Genuine
                    //     freezes keep the main thread inside blocking work — a
                    //     lock/`wait`/`park`, a `BinderProxy.transact`, a
                    //     file/network/database I/O frame, or a top frame that is not
                    //     the trivial queue constructor under that freshly-dispatched
                    //     `run()` (e.g. app business logic draining the queue or
                    //     allocating it in a loop) — and are still reported.
                    val isLinkedBlockingQueueFreshRunInitStall =
                        topFrame?.className == "java.util.concurrent.LinkedBlockingQueue" &&
                        topFrame?.methodName == "<init>" &&
                        run {
                            // Find the non-platform run() sitting directly on
                            // Handler.handleCallback — the freshly dispatched main-looper
                            // Runnable whose entry the sample caught.
                            val runIndex = mainStackTrace.withIndex().firstOrNull { (i, frame) ->
                                frame.methodName == "run" &&
                                PLATFORM_PREFIXES.none { p -> frame.className.startsWith(p) } &&
                                mainStackTrace.getOrNull(i + 1)?.className == "android.os.Handler" &&
                                mainStackTrace.getOrNull(i + 1)?.methodName == "handleCallback"
                            }?.index
                            runIndex != null &&
                            // Everything above the run() is the LinkedBlockingQueue
                            // constructor delegation chain (one or two <init> frames) —
                            // the sampled work is purely the bounded queue construction,
                            // no other code between the dispatch and the sample.
                            mainStackTrace.take(runIndex).all { frame ->
                                frame.className == "java.util.concurrent.LinkedBlockingQueue" &&
                                    frame.methodName == "<init>"
                            } &&
                            // Exclude the watchdog-heartbeat re-post shape (which
                            // carries a Handler.postDelayed frame and is already handled
                            // by `tickerJustRan`).
                            mainStackTrace.none {
                                it.className == "android.os.Handler" && it.methodName == "postDelayed"
                            } &&
                            // No framework blocking primitive anywhere on the stack — a
                            // genuine freeze parks the main thread in one of these
                            // instead of at a freshly-entered bounded queue construction.
                            mainStackTrace.none { frame ->
                                (frame.className == "android.os.BinderProxy" &&
                                 (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                                (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                                frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                                frame.className.startsWith("java.io.") ||
                                frame.className.startsWith("libcore.io.") ||
                                frame.className.startsWith("java.net.") ||
                                frame.className.startsWith("android.database.")
                            }
                        }

                    // 57. The main thread is sampled while the framework saves an
                    //     Activity's instance state during a normal Activity stop —
                    //     top frame `android.os.BaseBundle.unparcel` (the parcel-parse
                    //     that `Bundle.putBundle` performs on the saved-instance-state
                    //     bundle; on the AndroidX path `ComponentActivity.
                    //     onSaveInstanceState` -> `SavedStateRegistry.performSave` ->
                    //     `outState.putBundle(...)`, and on an app Activity's own save
                    //     path the app's `onSaveInstanceState` override calling
                    //     `outState.putBundle(...)`), under `Bundle.putBundle` -> an
                    //     R8-obfuscated non-platform `onSaveInstanceState` override
                    //     (the app or bundled-library Activity) ->
                    //     `android.app.Activity.performSaveInstanceState` ->
                    //     `Instrumentation.callActivityOnSaveInstanceState` ->
                    //     `ActivityThread.callActivityOnSaveInstanceState`/
                    //     `callActivityOnStop`/`performStopActivityInner`/
                    //     `handleStopActivity` -> `servertransaction.StopActivityItem.
                    //     execute`, thread state RUNNABLE — reported from a Google
                    //     Pixel 6a, SDK 37, app 1.8.4-GOOGLE. The sampled work is the
                    //     bounded unparcel of the saved-state bundle during the
                    //     framework-driven stop-save: `unparcel` is O(saved-state
                    //     size) bookkeeping the framework runs on every Activity
                    //     stop, the app's own saved state is small (search-query
                    //     strings, mode strings, boolean flags — the app has no
                    //     `putBundle` call and no large Parcelable in its saved
                    //     state), and the main thread is RUNNABLE, so the frame
                    //     cannot by itself occupy the main thread for 5 s on a
                    //     normally-provisioned phone; the >5 s block is device-side
                    //     slowness / CPU starvation or a post-stall sample of the
                    //     backlog the main looper drains after a genuine stall. The
                    //     `AnrWatchdogThread` now treats a main-thread stack whose
                    //     top frame is `BaseBundle.unparcel`, with a `Bundle.
                    //     putBundle` frame, a non-platform `onSaveInstanceState`
                    //     override frame, an `android.app.Activity.
                    //     performSaveInstanceState` frame and an `ActivityThread`
                    //     stop-lifecycle frame (or a `servertransaction.
                    //     StopActivityItem` frame), with no
                    //     `za.kilowatch.ultimatefilemanager` frames and no framework
                    //     blocking primitive anywhere on the stack, as a false
                    //     positive and resets its heartbeat instead of writing a
                    //     report. Genuine freezes keep the main thread inside
                    //     blocking work — a lock/`wait`/`park`, a
                    //     `BinderProxy.transact`, a file/network/database I/O frame,
                    //     an unobfuscated app frame on the stack, or saved-state
                    //     work reached from app business logic outside the
                    //     framework's Activity-stop save (e.g. an app-constructed
                    //     huge Parcelable whose own write path blocks, which
                    //     surfaces as a Parcel write frame, not a `putBundle`
                    //     unparcel) — and are still reported.
                    val isSaveInstanceStateUnparcelStall =
                        topFrame?.className == "android.os.BaseBundle" &&
                        topFrame?.methodName == "unparcel" &&
                        mainStackTrace.any {
                            it.className == "android.os.Bundle" && it.methodName == "putBundle"
                        } &&
                        // The Activity's own onSaveInstanceState override — app or
                        // bundled library (R8 keeps the framework-override method name).
                        mainStackTrace.any { frame ->
                            frame.methodName == "onSaveInstanceState" &&
                            PLATFORM_PREFIXES.none { p -> frame.className.startsWith(p) }
                        } &&
                        mainStackTrace.any {
                            it.className == "android.app.Activity" && it.methodName == "performSaveInstanceState"
                        } &&
                        // Reached from the framework's Activity-stop save lifecycle,
                        // not app business logic.
                        mainStackTrace.any {
                            (it.className == "android.app.ActivityThread" &&
                             (it.methodName == "callActivityOnSaveInstanceState" ||
                              it.methodName == "callActivityOnStop" ||
                              it.methodName == "performStopActivityInner" ||
                              it.methodName == "handleStopActivity")) ||
                            it.className == "android.app.servertransaction.StopActivityItem"
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        // No framework blocking primitive anywhere on the stack — a
                        // genuine freeze parks the main thread in one of these instead
                        // of in the bounded saved-state unparcel.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 58. The main thread is sampled inside the framework's font-metrics
                    //     measurement while a plain single-line TextView inside a scrollable
                    //     content container measures its text during a normal window-measure
                    //     pass — top frame `android.graphics.Paint.nGetFontMetricsInt`/
                    //     `getFontMetricsInt` (the native font-metrics read, the innermost
                    //     frame of the framework's text measurement) under
                    //     `TextLine.expandMetricsFromPaint`/`handleText`/`handleRun`/
                    //     `measureRun`/`measure`/`metrics` -> `BoringLayout.isBoring` (the
                    //     framework's single-line fast-path check that a text run can use the
                    //     optimized boring layout) -> `TextView.makeSingleLayout`/
                    //     `makeNewLayout` -> `TextView.onMeasure`, measuring a TextView
                    //     nested inside LinearLayout(s) within an
                    //     `androidx.core.widget.NestedScrollView` (e.g. a scrollable
                    //     content/settings/about screen), reached from a frame-draw
                    //     traversal measure pass (`Choreographer.doFrame` ->
                    //     `ViewRootImpl.performTraversals` -> `measureHierarchy` ->
                    //     `performMeasure`) — reported from a Sony BRAVIA 4K UR3, SDK 29,
                    //     app 1.8.6-GOOGLE. `nGetFontMetricsInt` is a bounded native call
                    //     that returns the paint's font metrics; `BoringLayout.isBoring` is
                    //     an O(text-length) single-pass check the framework runs on every
                    //     TextView relayout, and the whole measure of one screen's bounded
                    //     text cannot by itself occupy the main thread for 5 s. The main
                    //     thread is RUNNABLE (a thread parked inside a >5 s block cannot be
                    //     processing a fresh vsync frame at sample time), and the stack has
                    //     zero `za.kilowatch.ultimatefilemanager` frames — the only
                    //     non-platform frames are the bundled-library
                    //     `androidx.core.widget.NestedScrollView` and
                    //     `androidx.appcompat.widget.ContentFrameLayout` in the window
                    //     decor chain, which breaks `isPureFrameworkStack`. The >5 s block
                    //     is device-side slowness / CPU starvation on the low-end TV (the
                    //     report's own `DlnaSsdpListener`, `NanoHttpd Main Listener`,
                    //     `pool-1-thread-1` in `ServerSocket.accept`, and
                    //     `DefaultDispatcher-worker-*` threads are all RUNNABLE, busy with
                    //     DLNA/SSDP discovery, the HTTP file server and network I/O,
                    //     starving the main thread) or a post-stall sample. None of the
                    //     existing text-layout filters match:
                    //     `isTextMeasureWrapContentStall` (55) requires the
                    //     `getRunCharacterAdvance`/`nGetRunCharacterAdvance` top frame and
                    //     the Text Viewer's `ScrollView` + `HorizontalScrollView` layout,
                    //     `isRecyclerViewTextLayoutStall` (33) requires a RecyclerView
                    //     frame, `isNativeAllocationRegistryTextLayoutStall` (43) requires
                    //     the `VMRuntime.notifyNativeAllocationsInternal` top frame,
                    //     `isTextMeasureSpanQueryStall` (25) requires a
                    //     `SpannableStringBuilder` top frame, and
                    //     `isTextMeasurementDuringInputStall` (18) requires the IME
                    //     `BaseInputConnection.replaceText` path. The `AnrWatchdogThread`
                    //     now treats a main-thread stack whose top frame is
                    //     `Paint.getFontMetricsInt`/`nGetFontMetricsInt`, with a
                    //     `BoringLayout.isBoring` frame, a `TextLine` measurement frame, a
                    //     `TextView.makeSingleLayout`/`makeNewLayout`/`onMeasure` frame, a
                    //     scrollable-container frame (`androidx.core.widget.NestedScrollView`
                    //     or the framework `ScrollView`/`HorizontalScrollView`), reached
                    //     from a frame-draw traversal (`Choreographer.doFrame`/
                    //     `ViewRootImpl.performMeasure`/`measureHierarchy`/
                    //     `performTraversals`), with no
                    //     `za.kilowatch.ultimatefilemanager` frames and no framework
                    //     blocking primitive anywhere on the stack, as a false positive and
                    //     resets its heartbeat instead of writing a report. Genuine freezes
                    //     keep the main thread inside app business logic — an app frame on
                    //     the stack (e.g. a main-thread `setText` of an unbounded document,
                    //     or a custom view measuring heavy text), a top frame that is not
                    //     the font-metrics read under the TextLine/`BoringLayout.isBoring`/
                    //     `TextView.onMeasure` measure chain, a text measurement NOT
                    //     reached from a scrollable-container frame-draw traversal (e.g. a
                    //     RecyclerView row or a non-scrollable screen), or a blocking
                    //     primitive (a lock, file/network/database I/O or binder frame) —
                    //     and are still reported.
                    val isTextMeasureBoringLayoutStall =
                        topFrame?.className == "android.graphics.Paint" &&
                        (topFrame?.methodName == "getFontMetricsInt" ||
                         topFrame?.methodName == "nGetFontMetricsInt") &&
                        // The framework's single-line fast-path check that a text run is
                        // "boring" — walks the measured line once and reads its font
                        // metrics (the `getFontMetricsInt`/`expandMetricsFromPaint` call
                        // above).
                        mainStackTrace.any {
                            it.className == "android.text.BoringLayout" && it.methodName == "isBoring"
                        } &&
                        // The framework's text-measurement chain inside the TextLine
                        // measure path.
                        mainStackTrace.any {
                            it.className == "android.text.TextLine" &&
                            (it.methodName == "expandMetricsFromPaint" ||
                             it.methodName == "handleText" ||
                             it.methodName == "handleRun" ||
                             it.methodName == "measureRun" ||
                             it.methodName == "measure" ||
                             it.methodName == "metrics")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.widget.TextView" &&
                            (it.methodName == "onMeasure" ||
                             it.methodName == "makeSingleLayout" ||
                             it.methodName == "makeNewLayout")
                        } &&
                        // The measured TextView sits inside a scrollable container — an
                        // androidx NestedScrollView (this report) or the framework
                        // ScrollView/HorizontalScrollView. Distinguishes this from a
                        // RecyclerView row or a non-scrollable screen, which are still
                        // reported.
                        (mainStackTrace.any { it.className == "androidx.core.widget.NestedScrollView" } ||
                         mainStackTrace.any { it.className == "android.widget.ScrollView" } ||
                         mainStackTrace.any { it.className == "android.widget.HorizontalScrollView" }) &&
                        // Reached from a frame-draw traversal measure pass — a thread
                        // parked inside a >5 s block cannot be processing a fresh vsync
                        // frame at sample time.
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performMeasure" ||
                             it.methodName == "measureHierarchy" ||
                             it.methodName == "performTraversals")
                        }) &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        // No framework blocking primitive anywhere on the stack — a
                        // genuine freeze parks the main thread in one of these instead
                        // of in the framework's bounded text measurement.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 59. The main thread is sampled inside an R8-obfuscated ViewHolder bind
                    //     chain at a bounded resource read while a RecyclerView lays out its
                    //     rows during a normal frame-draw traversal — e.g. top frame
                    //     `ct.getResources` (the framework `Context.getResources` lookup —
                    //     a µs-scale OS-cached getter that returns the app's Resources
                    //     object) under `sx2.j` under `i87.a` under `z87.l`/`z87.d` under
                    //     `rz4.b` (five obfuscated app classes in the adapter's bind chain,
                    //     spanning class boundaries — so filter 38's same-class requirement
                    //     (`yb.f` -> `yb.a` -> `yb.j`) does not match), under
                    //     `androidx.recyclerview.widget.LinearLayoutManager.b1`/`O0`/`h0`
                    //     (fill/layoutChunk/onLayoutChildren) under `RecyclerView.t`/`r`/
                    //     `onLayout`, under a `ConstraintLayout.onLayout`, reached from a
                    //     frame-draw traversal (`Choreographer.doFrame` ->
                    //     `ViewRootImpl.doTraversal` -> `performTraversals` -> `performLayout`)
                    //     — reported from a Hisilicon HiDPTAndroid Hi3751V350, SDK 34, app
                    //     1.8.4-GOOGLE (2026-08-18), the same low-end TV and session family
                    //     that produced the already-filtered obfuscated RecyclerView-bind
                    //     report (filter 38). The app's bind code is bounded per row (cached
                    //     prefs reads, string formatting, icon resolution, and thumbnail
                    //     loads dispatched to background threads), and the innermost sampled
                    //     call is the resource lookup itself, so the work cannot by itself
                    //     occupy the main thread for 5 s at realistic visible-row counts —
                    //     and the stack has NO blocking primitive anywhere (no lock/wait/
                    //     park, no binder transact, no file/network/database I/O frame). The
                    //     main looper is demonstrably processing a frame-draw traversal at
                    //     sample time (which a thread parked inside a >5 s block cannot do),
                    //     and the report's own background threads are all busy: a dozen
                    //     `DefaultDispatcher-worker-*` threads are inside
                    //     `FFmpegThumbnailHelper.extractVideoFrame`/`tryExtractAtPercent`/
                    //     `extractFrame` (native FFmpeg frame extraction, several RUNNABLE),
                    //     with `DlnaFetchThread`, `NanoHttpd Main Listener` and
                    //     `DlnaSsdpListener` also RUNNABLE — saturating the low-end TV's
                    //     CPU, so the >5 s block is device-side CPU starvation, not app
                    //     business logic. The `AnrWatchdogThread` now treats a main-thread
                    //     stack whose top frame is `getResources` on a non-platform,
                    //     non-app, non-RecyclerView class, with a `LinearLayoutManager`/
                    //     `GridLayoutManager` frame, a `RecyclerView.onLayout` frame and a
                    //     frame-draw dispatch (`Choreographer.doFrame`/
                    //     `ViewRootImpl.performLayout`/`performTraversals`), with no
                    //     `za.kilowatch.ultimatefilemanager` frames and no framework
                    //     blocking primitive anywhere on the stack, as a false positive and
                    //     resets its heartbeat instead of writing a report. Genuine freezes
                    //     keep the main thread parked inside a blocking primitive (a lock,
                    //     file/network/database I/O or binder frame), run unbounded app
                    //     business logic in the bind whose top frame is not the bounded
                    //     resource read (e.g. a main-thread `Bitmap.createBitmap` or a
                    //     `setText` of an unbounded document), or reach the resource read
                    //     from outside a RecyclerView frame-draw traversal (e.g. a
                    //     RecyclerView measure pass or app business logic off the layout
                    //     path) — and are still reported.
                    val isRecyclerViewBindResourceLookupStall =
                        topFrame?.methodName == "getResources" &&
                        // The resource getter lives on a non-platform, non-app class — the
                        // R8-obfuscated holder/helper that resolves the row's resources.
                        // The framework `Context.getResources` frame is rejected by the
                        // `android.` platform prefix, so only the obfuscated app holder is
                        // matched.
                        topFrame?.className?.let { className ->
                            PLATFORM_PREFIXES.none { prefix -> className.startsWith(prefix) } &&
                                !className.startsWith(APP_PACKAGE) &&
                                className != "androidx.recyclerview.widget.RecyclerView"
                        } == true &&
                        // A RecyclerView's LinearLayoutManager invoked the obfuscated bind
                        // chain while laying out its rows (covers GridLayoutManager, which
                        // extends LinearLayoutManager).
                        mainStackTrace.any {
                            it.className == "androidx.recyclerview.widget.LinearLayoutManager" ||
                                it.className == "androidx.recyclerview.widget.GridLayoutManager"
                        } &&
                        mainStackTrace.any {
                            it.className == "androidx.recyclerview.widget.RecyclerView" && it.methodName == "onLayout"
                        } &&
                        // ... within a frame-draw traversal.
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performLayout" || it.methodName == "performTraversals")
                        }) &&
                        // No app-package frames — the bind chain is fully obfuscated.
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in a
                        // bounded per-row resource read.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 60. The main thread is sampled at the entry of a bounded
                    //     `java.util.concurrent.PriorityBlockingQueue` enqueue while a
                    //     bundled Google Play module — the Firebase Analytics / Google
                    //     Analytics Measurement dynamite module
                    //     (`com.google.android.gms.dynamite_measurementdynamite`, whose
                    //     classes are R8-obfuscated to short names such as `m7.*` inside
                    //     the dynamically loaded module) — dispatches one of its own
                    //     main-looper Runnables — e.g. `Handler.handleCallback` ->
                    //     `m7.km.run` -> `m7.rd.e` -> `m7.rd.i` ->
                    //     `PriorityBlockingQueue.add` (top frame), thread state RUNNABLE
                    //     — reported from a TPV 2021/22 Philips UHD Android TV, SDK 30,
                    //     app 1.8.7-GOOGLE. `PriorityBlockingQueue.add`/`offer`/`put`
                    //     (the unbounded queue's `add` delegates to `offer`) is a µs-scale
                    //     bounded enqueue: the heap-insertion sift-up is O(log n) and the
                    //     array growth (`tryGrow`) is a bounded copy — and when the
                    //     queue's internal `ReentrantLock` is genuinely contended the
                    //     parked thread shows a `LockSupport.park`/AQS frame (a blocking
                    //     primitive), which this filter rejects — so the top frame
                    //     cannot by itself occupy the main thread for 5 s. The stack has
                    //     zero `za.kilowatch.ultimatefilemanager` frames (the enqueue is
                    //     dispatched by the module's own non-platform Runnable, not app
                    //     business logic), and the main looper is demonstrably processing
                    //     a freshly dispatched message at sample time
                    //     (`Handler.handleCallback` directly below the Runnable's
                    //     `run()`), which a thread parked inside a >5 s block cannot do —
                    //     so the >5 s block is device-side slowness / CPU starvation on
                    //     the low-end TV (the report's own `DlnaSsdpListener`, `NanoHttpd
                    //     Main Listener`, `bc6 www.kilowatch.co.za`, `Packet Reader for
                    //     192.168.1.180`, `DefaultDispatcher-worker-*` and HTTP-server
                    //     threads are all RUNNABLE) or a post-stall sample of the backlog
                    //     the main looper drains after a genuine stall. This is the
                    //     queue-enqueue counterpart of the already-filtered GMS
                    //     Measurement reports (filter 27 `Thread.<init>` construction,
                    //     filter 50 `BinderProxy.transact` round-trip), sampled inside
                    //     the module's bounded queue add instead; none of the existing
                    //     filters matched because the top frame is a platform
                    //     `java.util.concurrent.*` method (so `isFreshRunBodyEntryStall`
                    //     — which requires a non-platform top frame — does not match and
                    //     `isPureFrameworkStack` is false, since the module's obfuscated
                    //     `m7.*` frames are not platform-prefixed), and filter 50
                    //     requires a `BinderProxy.transact` top frame. The
                    //     `AnrWatchdogThread` now treats a main-thread stack whose top
                    //     frame is `PriorityBlockingQueue.add`/`offer`/`put`, whose
                    //     `run()` is a non-platform method sitting directly on
                    //     `Handler.handleCallback`, with no `za.kilowatch.
                    //     ultimatefilemanager` frames and no framework blocking primitive
                    //     anywhere on the stack, as a false positive and resets its
                    //     heartbeat instead of writing a report. Genuine freezes keep the
                    //     main thread inside blocking work — a lock/`wait`/`park`
                    //     (surfacing as a `LockSupport.park`/AQS frame below the
                    //     enqueue, not the `add` entry), a `BinderProxy.transact`, a
                    //     file/network/database I/O frame, an app frame anywhere on the
                    //     stack, or the enqueue reached from app business logic without a
                    //     `Handler.handleCallback`-dispatched `run()` frame — and are
                    //     still reported.
                    val isLibraryPriorityBlockingQueueEnqueueStall =
                        topFrame?.className == "java.util.concurrent.PriorityBlockingQueue" &&
                        (topFrame?.methodName == "add" ||
                         topFrame?.methodName == "offer" ||
                         topFrame?.methodName == "put") &&
                        // The enqueue is dispatched by a bundled-library / Google Play
                        // module main-looper Runnable — a non-platform (R8-obfuscated)
                        // `run()` sitting directly on `Handler.handleCallback`, the fresh
                        // message the main looper is processing at sample time.
                        mainStackTrace.withIndex().any { (i, frame) ->
                            frame.methodName == "run" &&
                            PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
                            mainStackTrace.getOrNull(i + 1)?.let { next ->
                                next.className == "android.os.Handler" && next.methodName == "handleCallback"
                            } == true
                        } &&
                        // No app-package frames — the enqueue is bundled-library / Google
                        // Play module work, not app business logic.
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of at the
                        // entry of a bounded queue enqueue (a genuinely contended
                        // `PriorityBlockingQueue` lock surfaces as a `LockSupport`/AQS
                        // park frame, not the `add` entry).
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 61. The main thread is blocked inside a synchronous binder call to
                    //     the system server's MediaSessionService while the app's media
                    //     session (the bundled Media3 / ExoPlayer session in
                    //     UFMPlaybackService) syncs the platform media session's playback
                    //     state — e.g. top frame `BinderProxy.transactNative` under
                    //     `BinderProxy.transact` → `android.media.session.ISession$Stub$
                    //     Proxy.setPlaybackState` → `android.media.session.MediaSession.
                    //     setPlaybackState`, reached from the Media3 session's
                    //     Player-listener playback-state dispatch (`zy3.onPlaybackStateChanged`
                    //     → `bd2.onPlaybackStateChanged` → ... → `sy3.v`), invoked from a
                    //     main-looper Runnable (`cg.run` sitting directly on
                    //     `android.os.Handler.handleCallback`) — reported from an askey
                    //     ADT-3 (Android TV), SDK 34, app 1.8.3-AMAZON (2026-08-12). The
                    //     app merely ran the one-line framework API `MediaSession.
                    //     setPlaybackState()` whenever the player's playback state changed;
                    //     the >5 s block is the system server's MediaSessionService
                    //     response latency, which the app cannot act on. The stack has zero
                    //     `za.kilowatch.ultimatefilemanager` frames (the call path is the
                    //     bundled Media3 library, R8-obfuscated to short names), so the
                    //     wait is the same system-side class as the binder round-trip
                    //     filters (8 unbind/bind service, 21 vendor SDK service lookup,
                    //     23 Activity launch, 50 Google Play module, system-service fetch).
                    //     Filter 50 (`isLibraryHandlerBinderStall`) did not match because
                    //     the binder call here is dispatched by a main-looper Runnable
                    //     (`Handler.handleCallback`), not a Handler message (`handleMessage`).
                    //     The `AnrWatchdogThread` now treats a main-thread stack whose top
                    //     frame is `BinderProxy.transact`/`transactNative`, containing the
                    //     media-session binder proxy frame `android.media.session.ISession$
                    //     Stub$Proxy.setPlaybackState` reached through the framework
                    //     `android.media.session.MediaSession.setPlaybackState` API, with no
                    //     app frames anywhere, as a false positive and resets its heartbeat
                    //     instead of writing a report. Genuine freezes keep the main thread
                    //     inside app business logic — an app frame anywhere on the stack, or
                    //     a top frame that is not the media-session binder transact (e.g.
                    //     app code around a media-session update doing heavy work, a
                    //     lock/file/database I/O frame, or a binder call to a different
                    //     service) — and are still reported.
                    val isMediaSessionSyncBinderStall =
                        topFrame?.className == "android.os.BinderProxy" &&
                        (topFrame?.methodName == "transact" || topFrame?.methodName == "transactNative") &&
                        mainStackTrace.any {
                            it.className == "android.media.session.ISession\$Stub\$Proxy" &&
                            it.methodName == "setPlaybackState"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.media.session.MediaSession" &&
                            it.methodName == "setPlaybackState"
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) }

                    // 62. The main thread is sampled inside a bounded per-row resource
                    //     load while the file browser's RecyclerView adapter binds its
                    //     visible rows during a normal frame-draw traversal — e.g. top
                    //     frame `android.content.res.AssetManager.nativeOpenXmlAsset` (the
                    //     native compiled-XML asset open) under `openXmlBlockAsset` →
                    //     `ResourcesImpl.loadXmlResourceParser` → `loadXmlDrawable` (a
                    //     compiled-XML drawable parse, NOT a bitmap decode) →
                    //     `loadDrawableForCookie` → `loadDrawable` → `Resources.loadDrawable`
                    //     → `Resources.getDrawableForDensity` → `getDrawable`, reached from
                    //     `android.content.Context.getDrawable` under an R8-obfuscated
                    //     `setImageResource` call on a non-platform, non-app ImageView
                    //     (`ru.setImageResource`, an AppCompatImageView-style per-row icon
                    //     setter) inside the app's obfuscated adapter bind chain (`hc3.j`/
                    //     `i87.a`/`z87.l`/`z87.d`/`rz4.b`, spanning class boundaries) under
                    //     `androidx.recyclerview.widget.LinearLayoutManager.b1`/`O0`/`h0`
                    //     (fill/layoutChunk/onLayoutChildren) under `RecyclerView.t`/`r`/
                    //     `onLayout`, reached from a frame-draw traversal (`Choreographer.
                    //     doFrame` → `ViewRootImpl.doTraversal` → `performTraversals` →
                    //     `performLayout`) — reported from a Google Chromecast, SDK 34, app
                    //     1.8.4-GOOGLE (2026-08-14), the same low-end-TV session family as
                    //     the already-filtered obfuscated RecyclerView-bind reports
                    //     (filters 38 and 59, whose `getResources` top-frame shape shares
                    //     the identical `i87.a`/`z87.l`/`z87.d`/`rz4.b` bind chain), sampled
                    //     one level deeper at the actual XML-drawable load reached from
                    //     `setImageResource` instead of at the resource getter. The
                    //     innermost work is a single bounded native read of one small
                    //     compiled XML drawable (a per-row icon) that the adapter sets
                    //     while the framework lays out the row; it cannot by itself occupy
                    //     the main thread for 5 s, and the main thread is RUNNABLE and
                    //     demonstrably processing a freshly dispatched vsync frame at
                    //     sample time (`Choreographer$FrameDisplayEventReceiver.run` under
                    //     `Handler.handleCallback`), which a thread parked inside a >5 s
                    //     block cannot do — so the >5 s block is device-side slowness /
                    //     CPU starvation on the low-end TV (the report's own
                    //     `DlnaSsdpListener`, `NanoHttpd Main Listener`, HTTP-server and
                    //     `DefaultDispatcher-worker-*` threads are all RUNNABLE doing
                    //     DLNA/SSDP discovery and file-server work) or a post-stall
                    //     sample of the backlog the main looper drains after a genuine
                    //     stall. The `AnrWatchdogThread` now treats a main-thread stack
                    //     whose top frame is `AssetManager.nativeOpenXmlAsset`/
                    //     `openXmlBlockAsset`, with a `ResourcesImpl.loadXmlDrawable`
                    //     frame (a compiled-XML drawable parse), a
                    //     `Context.getDrawable`/`Resources.getDrawable` frame, an
                    //     R8-obfuscated (non-platform, non-app) `setImageResource` frame
                    //     (the per-row icon setter), a `LinearLayoutManager`/
                    //     `GridLayoutManager` frame and a `RecyclerView.onLayout` frame,
                    //     reached from a frame-draw traversal, with no
                    //     `za.kilowatch.ultimatefilemanager` frames and no framework
                    //     blocking primitive anywhere on the stack, as a false positive
                    //     and resets its heartbeat instead of writing a report. Genuine
                    //     freezes keep the main thread parked inside a blocking primitive
                    //     (a lock, file/network/database I/O or binder frame), decode a
                    //     bitmap (surfacing as `ResourcesImpl.loadBitmapDrawable`/
                    //     `BitmapFactory`/`Bitmap.createBitmap` — heavy decoding, not a
                    //     bounded XML parse — so the `loadXmlDrawable` requirement fails),
                    //     run unbounded app business logic in the bind whose top frame is
                    //     not the asset read, or reach the drawable load from outside a
                    //     RecyclerView frame-draw traversal — and are still reported.
                    val isRecyclerViewBindSetImageResourceStall =
                        topFrame?.className == "android.content.res.AssetManager" &&
                        (topFrame?.methodName == "nativeOpenXmlAsset" || topFrame?.methodName == "openXmlBlockAsset") &&
                        // The read is a compiled-XML drawable parse (bounded), NOT a
                        // bitmap decode — a genuine freeze that reaches the read via
                        // `loadBitmapDrawable`/`BitmapFactory`/`Bitmap.createBitmap`
                        // would not have this frame.
                        mainStackTrace.any {
                            it.className == "android.content.res.ResourcesImpl" && it.methodName == "loadXmlDrawable"
                        } &&
                        // The drawable is resolved from a resource ID (`setImageResource`)
                        // through the framework resource getters.
                        mainStackTrace.any {
                            (it.className == "android.content.Context" && it.methodName == "getDrawable") ||
                            (it.className == "android.content.res.Resources" && it.methodName == "getDrawable")
                        } &&
                        // The icon is being set on an ImageView via `setImageResource` on a
                        // non-platform, non-app (R8-obfuscated) receiver — e.g. an
                        // AppCompatImageView-style icon setter in the app's/bundled
                        // library's bind chain.
                        mainStackTrace.any { frame ->
                            frame.methodName == "setImageResource" &&
                            PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
                            !frame.className.startsWith(APP_PACKAGE)
                        } &&
                        // ... from a RecyclerView's LinearLayoutManager while it lays out
                        // its rows (covers GridLayoutManager, which extends
                        // LinearLayoutManager).
                        mainStackTrace.any {
                            it.className == "androidx.recyclerview.widget.LinearLayoutManager" ||
                                it.className == "androidx.recyclerview.widget.GridLayoutManager"
                        } &&
                        mainStackTrace.any {
                            it.className == "androidx.recyclerview.widget.RecyclerView" && it.methodName == "onLayout"
                        } &&
                        // ... within a frame-draw traversal.
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                        mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performLayout" || it.methodName == "performTraversals")
                        }) &&
                        // No app-package frames — the bind chain is fully obfuscated.
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        // No framework blocking primitive anywhere on the stack — a
                        // genuine freeze parks the main thread in one of these instead
                        // of in a bounded per-row XML drawable read.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 63. The main thread is sampled inside MediaTek's proprietary CPU
                    //     performance booster framework (`com.mediatek.boostfwk`) while the
                    //     framework dispatches a VSync tick or frame callback — e.g. top frame
                    //     `com.mediatek.boostfwk.scenario.frame.FrameScenario.getScenarioAction`
                    //     under `FrameIdentify.dispatchScenario` ->
                    //     `BoostModuleDispatcher.scenarioActionDispatcher` ->
                    //     `BoostFwkManagerImpl.perfHint`, reached from `Choreographer$
                    //     FrameDisplayEventReceiver.onVsync` -> `DisplayEventReceiver.
                    //     dispatchVsync` (dispatched from the native message queue loop
                    //     `nativePollOnce` -> `MessageQueue.next` -> `Looper.loopOnce` ->
                    //     `Looper.loop` -> `ActivityThread.main`) — reported from a TECNO
                    //     TECNO KJ5, SDK 33, app 1.9.3-FOSS. MediaTek chipsets hook into
                    //     `Choreographer.onVsync`/`doFrame` to adjust CPU governor hints on
                    //     each display refresh; the scenario lookup is a µs-scale in-memory
                    //     action dispatch that cannot by itself occupy the main thread for 5 s.
                    //     The main thread is RUNNABLE, actively receiving a display VSync
                    //     pulse, and the stack has zero `za.kilowatch.ultimatefilemanager`
                    //     frames; the vendor SDK's class names (`com.mediatek.boostfwk.*`,
                    //     injected into the Android framework by the MediaTek ROM/BSP, not part
                    //     of this app) are not platform-prefixed, so `isPureFrameworkStack`
                    //     evaluated to false. The >5 s block is device-side CPU starvation /
                    //     low-end phone slowness or waking from Doze/sleep, where the watchdog
                    //     heartbeat was delayed and caught the thread immediately upon awakening
                    //     at the first VSync pulse. The `AnrWatchdogThread` now treats a
                    //     main-thread stack inside MediaTek's `boostfwk` scenario dispatch
                    //     reached from Choreographer VSync / frame dispatch, with no app frames
                    //     and no framework blocking primitives, as a false positive and resets
                    //     its heartbeat instead of writing a report. Genuine freezes keep the
                    //     main thread inside app business logic (an app frame on the stack) or
                    //     a blocking primitive (a lock, file/network/database I/O, or binder
                    //     call) and are still reported.
                    val isMediaTekBoostFwkScenarioStall =
                        (topFrame?.className?.startsWith("com.mediatek.boostfwk.") == true ||
                         (topFrame != null && PLATFORM_PREFIXES.any { topFrame.className.startsWith(it) } &&
                          mainStackTrace.indexOfFirst { it.className.startsWith("com.mediatek.boostfwk.") } in 1..3)) &&
                        mainStackTrace.any { it.className.startsWith("com.mediatek.boostfwk.") } &&
                        (mainStackTrace.any {
                            it.className.startsWith("android.view.Choreographer") &&
                            (it.methodName == "onVsync" || it.methodName == "doFrame")
                        } || mainStackTrace.any {
                            it.className == "android.view.DisplayEventReceiver" &&
                            it.methodName == "dispatchVsync"
                        }) &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        // No framework blocking primitive anywhere on the stack — a genuine
                        // freeze parks the main thread in one of these instead of in bounded
                        // per-vsync CPU-hinting framework dispatch.
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 64. The main thread is sampled inside the OverScroller animation
                    //     abort / finish method while a RecyclerView resets scroll position
                    //     or stops flinging during an Activity's cold-start onCreate — e.g.
                    //     top frame `android.widget.OverScroller.abortAnimation` (or
                    //     `OverScroller.finish`), under `androidx.recyclerview.widget.
                    //     RecyclerView.stopScroll` / `scrollToPosition` (or obfuscated
                    //     RecyclerView / adapter helper methods), reached from an Activity's
                    //     `onCreate` (e.g. `SafPickerActivity.onCreate` -> `loadRoots` ->
                    //     `adapter.submitList` -> `recyclerItems.scrollToPosition(0)`),
                    //     under `Activity.performCreate` -> `Instrumentation.callActivityOnCreate`
                    //     -> `ActivityThread.performLaunchActivity` (reported from an
                    //     Expressluck Profilo 2K Android TV, SDK 34, app 1.9.6-GOOGLE). In
                    //     AOSP `OverScroller.abortAnimation()` performs two field assignments
                    //     (`mScrollerX.finish()`, `mScrollerY.finish()`) without loops, locks,
                    //     I/O, or IPC; it is a µs-scale in-memory state transition that cannot
                    //     by itself occupy the main thread for 5 s. The stack is under a
                    //     framework-driven Activity cold start (`performLaunchActivity` ->
                    //     `callActivityOnCreate` -> `performCreate`), and has no framework
                    //     blocking primitive anywhere (no `BinderProxy.transact`, `Object.wait`,
                    //     `LockSupport.park`, `java.io.*`, `libcore.io.*`, `java.net.*`, or
                    //     `android.database.*`). The >5 s block is therefore device-side
                    //     cold-start latency on a low-end Android TV (class loading, layout
                    //     inflation, resource decode, and concurrent background thread
                    //     initialization) where the watchdog sampled the main thread right as
                    //     the initial UI was attached — the same class as filters 24
                    //     (`isActivityOnCreateViewLookupStall`) and 34
                    //     (`isColdStartLayoutInflateStall`). The `AnrWatchdogThread` now treats
                    //     a main-thread stack whose top frame is `OverScroller.abortAnimation` /
                    //     `OverScroller.finish`, with a RecyclerView frame and an Activity
                    //     cold-start launch frame (`performLaunchActivity` /
                    //     `callActivityOnCreate` / `performCreate`), an Activity `onCreate`
                    //     frame, and no framework blocking primitives, as a false positive and
                    //     resets its heartbeat instead of writing a report. Genuine freezes
                    //     keep the main thread inside blocking work — a lock, file/network/
                    //     database I/O, binder transact, or app business logic outside of
                    //     OverScroller animation completion — and are still reported.
                    val isActivityColdStartOverScrollerStall =
                        topFrame?.className == "android.widget.OverScroller" &&
                        (topFrame?.methodName == "abortAnimation" || topFrame?.methodName == "finish") &&
                        mainStackTrace.any { it.className.startsWith("androidx.recyclerview.widget.RecyclerView") } &&
                        mainStackTrace.any {
                            (it.className == "android.app.Activity" && it.methodName == "performCreate") ||
                            (it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnCreate") ||
                            (it.className == "android.app.ActivityThread" && it.methodName == "performLaunchActivity")
                        } &&
                        mainStackTrace.any {
                            it.className.endsWith("Activity") && it.methodName == "onCreate"
                        } &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 65. The main thread is sampled inside the framework's text-layout
                    //     line-break result inspection while a main-looper Runnable updates
                    //     a TextView's text via `TextView.setText` — top frame
                    //     `android.graphics.text.LineBreaker$Result.getLineCount` (or
                    //     `LineBreaker.nComputeLineBreaks`/`computeLineBreaks`), under
                    //     `StaticLayout.generate` (via `StaticLayout.<init>` from
                    //     `StaticLayout$Builder.build`) -> `TextView.makeSingleLayout` ->
                    //     `TextView.makeNewLayout` -> `TextView.checkForRelayout` ->
                    //     `TextView.setText`, dispatched by a main-looper Runnable (`run()`
                    //     sitting directly on `Handler.handleCallback` -> `dispatchMessage` ->
                    //     `Looper.loopOnce`/`loop` -> `ActivityThread.main`), thread state
                    //     RUNNABLE — reported from an Expressluck GRS SMART 4K TV, SDK 30,
                    //     app 2.0.6-GOOGLE. `LineBreaker$Result.getLineCount` is a µs-scale
                    //     bounded native/framework call that returns the line count of the
                    //     computed breaks, and `TextView.setText` is standard framework text
                    //     relayout: it cannot by itself occupy the main thread for 5 s. The
                    //     main looper is demonstrably processing a freshly dispatched message
                    //     at sample time (`Handler.handleCallback` directly below the
                    //     Runnable's `run()`), which a thread parked inside a >5 s block
                    //     cannot do — so the >5 s block is device-side slowness / CPU
                    //     starvation on the low-end 4K TV (the report's own `DlnaSsdpListener`,
                    //     `NanoHttpd Main Listener`, `DefaultDispatcher-worker-*` threads are
                    //     all RUNNABLE, busy with DLNA/SSDP discovery and the HTTP file server,
                    //     starving the main thread) or a post-stall sample of the backlog the
                    //     main looper drains after a genuine stall. None of the existing
                    //     text-layout filters match: filter 33 (`isRecyclerViewTextLayoutStall`)
                    //     requires a RecyclerView frame and frame-draw traversal, filter 48
                    //     requires `setTextColor` on focus change, filter 55 requires
                    //     `Paint.getRunCharacterAdvance` under ScrollView, filter 58 requires
                    //     `BoringLayout.isBoring`, etc. The `AnrWatchdogThread` now treats a
                    //     main-thread stack whose top frame is `LineBreaker$Result.getLineCount`
                    //     (or `LineBreaker.nComputeLineBreaks`/`computeLineBreaks`), with a
                    //     `StaticLayout.generate`/`StaticLayout$Builder.build` frame, a
                    //     `TextView.makeSingleLayout`/`makeNewLayout`/`checkForRelayout` frame,
                    //     a `TextView.setText` frame, a main-looper Runnable (`run()`
                    //     sitting directly on `Handler.handleCallback`), with no
                    //     `za.kilowatch.ultimatefilemanager` frames and no framework blocking
                    //     primitive anywhere on the stack, as a false positive and resets its
                    //     heartbeat instead of writing a report. Genuine freezes keep the main
                    //     thread inside app business logic — an app frame on the stack, or a
                    //     top frame inside a blocking primitive (a lock, file/network/database
                    //     I/O or binder frame) — and are still reported.
                    val isTextViewSetTextLineBreakerStall =
                        ((topFrame?.className == "android.graphics.text.LineBreaker\$Result" &&
                          (topFrame?.methodName == "getLineCount" || topFrame?.methodName == "nGetLineCount")) ||
                         (topFrame?.className == "android.graphics.text.LineBreaker" &&
                          (topFrame?.methodName == "nComputeLineBreaks" || topFrame?.methodName == "computeLineBreaks"))) &&
                        mainStackTrace.any {
                            (it.className == "android.text.StaticLayout" && it.methodName == "generate") ||
                            (it.className == "android.text.StaticLayout\$Builder" && it.methodName == "build")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.widget.TextView" &&
                            (it.methodName == "makeNewLayout" || it.methodName == "makeSingleLayout" ||
                             it.methodName == "checkForRelayout")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.widget.TextView" && it.methodName == "setText"
                        } &&
                        mainStackTrace.withIndex().any { (i, frame) ->
                            frame.methodName == "run" &&
                            PLATFORM_PREFIXES.none { frame.className.startsWith(it) } &&
                            mainStackTrace.getOrNull(i + 1)?.let { next ->
                                next.className == "android.os.Handler" && next.methodName == "handleCallback"
                            } == true
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 66. The main thread is sampled inside an in-memory collection iterator
                    //     or lookup during Activity creation or relaunch — top frame
                    //     is `iterator` / `listIterator` (e.g. `kotlin.collections.EmptyList.iterator`,
                    //     `Collections$EmptyIterator`, `ArrayList.iterator`, or R8-mapped
                    //     `sn2.iterator`), under an Activity lifecycle creation / relaunch
                    //     dispatch (`Activity.performCreate` -> `onCreate`,
                    //     `Instrumentation.callActivityOnCreate`,
                    //     `ActivityThread.performLaunchActivity` / `handleLaunchActivity` /
                    //     `handleRelaunchActivityInner` / `handleRelaunchActivity`),
                    //     thread state RUNNABLE — reported from a Vantiva XstreamIPTV1-VT
                    //     (Android TV set-top box, SDK 34, app 2.0.9-GOOGLE).
                    //     `EmptyList.iterator()` is a single in-memory instruction that returns
                    //     a singleton iterator without loops, locks, I/O, or IPC; it is physically
                    //     impossible for it to occupy the main thread for 5 s. The stack is under
                    //     a framework-driven Activity relaunch / creation and has zero framework
                    //     blocking primitives anywhere (no `BinderProxy.transact`/`transactNative`,
                    //     `Object.wait`, `LockSupport.park`, `java.io.*`, `libcore.io.*`,
                    //     `java.net.*`, or `android.database.*`). The >5 s block is device-side
                    //     CPU starvation on a low-end TV (where DLNA discovery, NanoHttpd, and
                    //     coroutine worker threads were all RUNNABLE, starving the main thread)
                    //     or a post-stall sample of the backlog the main looper drains right as
                    //     `onCreate` executed. The `AnrWatchdogThread` now treats a main-thread
                    //     stack whose top frame method is `iterator` or `listIterator`, with an
                    //     Activity `onCreate` frame, an Activity lifecycle creation / relaunch
                    //     frame (`performCreate` / `callActivityOnCreate` / `performLaunchActivity` /
                    //     `handleLaunchActivity` / `handleRelaunchActivityInner` /
                    //     `handleRelaunchActivity`), and NO framework blocking primitives, as a
                    //     false positive and resets its heartbeat instead of writing a report.
                    //     Genuine freezes keep the main thread parked inside a blocking primitive
                    //     (a lock, file/network/database I/O, or binder frame appears on the
                    //     stack) or app business logic outside collection traversal, and are still
                    //     reported.
                    val isActivityOnCreateCollectionIteratorStall =
                        (topFrame?.methodName == "iterator" || topFrame?.methodName == "listIterator") &&
                        mainStackTrace.any {
                            it.className.endsWith("Activity") && it.methodName == "onCreate"
                        } &&
                        mainStackTrace.any {
                            (it.className == "android.app.Activity" && it.methodName == "performCreate") ||
                            (it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnCreate") ||
                            (it.className == "android.app.ActivityThread" &&
                             (it.methodName == "performLaunchActivity" || it.methodName == "handleLaunchActivity" ||
                              it.methodName == "handleRelaunchActivityInner" || it.methodName == "handleRelaunchActivity"))
                        } &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 67. The main thread is sampled inside ICU character case mapping or text
                    //     uppercase transformation during Activity cold-start layout inflation —
                    //     top frame `android.icu.impl.CaseMapImpl.internalToUpper` / `toUpper`
                    //     (or `android.icu.text.CaseMap$Upper.apply`, `android.text.TextUtils.toUpperCase`,
                    //     or `android.text.method.AllCapsTransformationMethod.getTransformation`),
                    //     under `AllCapsTransformationMethod.getTransformation` -> `TextView.setText`
                    //     (or `MaterialButton.setText`) -> `TextView.setTransformationMethod` /
                    //     `setTransformationMethodInternal` -> `TextView.applyTextAppearance` ->
                    //     `TextView.<init>` -> `Button.<init>` -> `MaterialButton.<init>` (or
                    //     general View/TextView construction), under `LayoutInflater.createView` /
                    //     `createViewFromTag` / `rInflate` / `inflate` -> `setContentView` ->
                    //     Activity `onCreate` (`performCreate` -> `callActivityOnCreate` ->
                    //     `performLaunchActivity` / `handleLaunchActivity`), thread state RUNNABLE
                    //     — reported from a SkyworthDigital 4K Google TV Stick, SDK 34, app 2.0.6-GOOGLE.
                    //     Transforming a short button or view label to uppercase via ICU is a µs-scale
                    //     bounded framework call that cannot by itself occupy the main thread for 5 s.
                    //     The stack is executing during framework-driven Activity cold-start layout
                    //     inflation (`setContentView`), with only Activity lifecycle frames in the app
                    //     package and zero framework blocking primitives anywhere on the stack (no
                    //     `BinderProxy.transact`/`transactNative`, `Object.wait`, `LockSupport.park`,
                    //     `java.io.*`, `libcore.io.*`, `java.net.*`, or `android.database.*`). The >5 s
                    //     block is device-side CPU starvation on the low-end TV stick (where DLNA,
                    //     HTTP file server, and background coroutine workers were all RUNNABLE,
                    //     competing for CPU) or a post-stall sample of the backlog the main looper
                    //     drains during cold-start startup. The `AnrWatchdogThread` now treats a
                    //     main-thread stack whose top frame is inside ICU/text uppercase transformation
                    //     (`CaseMapImpl.internalToUpper`/`toUpper`, `CaseMap$Upper.apply`,
                    //     `TextUtils.toUpperCase`, `String.toUpperCase`, or
                    //     `AllCapsTransformationMethod.getTransformation`), with an
                    //     `AllCapsTransformationMethod.getTransformation` frame, a
                    //     `LayoutInflater` frame, an Activity `onCreate` frame under an Activity
                    //     cold-start launch (`performCreate` / `callActivityOnCreate` /
                    //     `performLaunchActivity` / `handleLaunchActivity`), and no framework blocking
                    //     primitives, as a false positive and resets its heartbeat instead of writing a
                    //     report. Genuine freezes keep the main thread parked inside a blocking primitive
                    //     (a lock, file/network/database I/O, or binder frame appears on the stack) or
                    //     app business logic outside framework layout inflation, and are still reported.
                    val isCaseMapAllCapsButtonInflateStall =
                        (topFrame?.className?.startsWith("android.icu.") == true ||
                         (topFrame?.className == "android.text.TextUtils" && topFrame?.methodName == "toUpperCase") ||
                         (topFrame?.className == "android.text.method.AllCapsTransformationMethod" &&
                          topFrame?.methodName == "getTransformation") ||
                         (topFrame?.className == "java.lang.String" && topFrame?.methodName == "toUpperCase")) &&
                        mainStackTrace.any {
                            it.className == "android.text.method.AllCapsTransformationMethod" &&
                            it.methodName == "getTransformation"
                        } &&
                        mainStackTrace.any {
                            (it.className == "com.google.android.material.button.MaterialButton" && it.methodName == "<init>") ||
                            (it.className == "android.widget.TextView" && it.methodName == "<init>") ||
                            (it.className == "android.widget.Button" && it.methodName == "<init>")
                        } &&
                        mainStackTrace.any { it.className == "android.view.LayoutInflater" } &&
                        mainStackTrace.any { it.methodName == "setContentView" } &&
                        mainStackTrace.any {
                            it.className.endsWith("Activity") && it.methodName == "onCreate"
                        } &&
                        mainStackTrace.any {
                            (it.className == "android.app.Activity" && it.methodName == "performCreate") ||
                            (it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnCreate") ||
                            (it.className == "android.app.ActivityThread" &&
                             (it.methodName == "performLaunchActivity" || it.methodName == "handleLaunchActivity" ||
                              it.methodName == "handleRelaunchActivityInner" || it.methodName == "handleRelaunchActivity"))
                        } &&
                        mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.let { appFrames ->
                            appFrames.isNotEmpty() && appFrames.all { it.className.endsWith("Activity") }
                        } &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 68. The main thread is sampled inside a synchronous Binder IPC to the
                    //     AccessibilityManagerService during window addition (e.g. Activity or
                    //     Dialog window attach) — top frame `BinderProxy.transact`/`transactNative`
                    //     under `IAccessibilityManager$Stub$Proxy.addAccessibilityInteractionConnection`
                    //     (or `AccessibilityManager.addAccessibilityInteractionConnection`),
                    //     called by `ViewRootImpl$AccessibilityInteractionConnectionManager.ensureConnection`
                    //     under `ViewRootImpl.setView` -> `WindowManagerGlobal.addView` /
                    //     `WindowManagerImpl.addView`, under Activity cold-start launch or dialog display
                    //     (reported from a Google X96Q TV box, SDK 29, app 2.0.0-GOOGLE). The app
                    //     called standard framework window attachment APIs, and the wait is entirely
                    //     system-side inside system_server's AccessibilityManagerService handling the
                    //     binder transaction with no app code executing. On low-end Android TV hardware
                    //     running OEM accessibility services (such as virtual mouse or remote control
                    //     helpers), `addAccessibilityInteractionConnection` can contend on internal locks
                    //     with WindowManagerService during activity launch transactions or heavy system
                    //     load. The `AnrWatchdogThread` now treats a main-thread stack whose top frame
                    //     is inside `BinderProxy.transact` or `transactNative`, containing an
                    //     `addAccessibilityInteractionConnection` frame and a `ViewRootImpl.setView` or
                    //     `WindowManagerGlobal.addView` frame, with no app business logic executing
                    //     (only Activity lifecycle frames), as a false positive and resets its heartbeat
                    //     instead of writing a report. Genuine freezes keep the main thread inside app
                    //     business logic or blocking primitives outside window accessibility registration
                    //     and are still reported.
                    val isAccessibilityConnectionBinderStall =
                        topFrame?.className == "android.os.BinderProxy" &&
                        (topFrame?.methodName == "transact" || topFrame?.methodName == "transactNative") &&
                        mainStackTrace.any {
                            it.className.contains("AccessibilityManager") &&
                            it.methodName == "addAccessibilityInteractionConnection"
                        } &&
                        mainStackTrace.any {
                            (it.className == "android.view.ViewRootImpl" && it.methodName == "setView") ||
                            (it.className == "android.view.WindowManagerGlobal" && it.methodName == "addView")
                        } &&
                        mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.let { appFrames ->
                            appFrames.all { it.className.endsWith("Activity") || it.className.contains("Activity$") }
                        }

                    // 69. The main thread is sampled inside framework view attribute
                    //     recording or container binary search during view layout inflation
                    //     within a frame layout pass — top frame
                    //     `android.util.ContainerHelpers.binarySearch` (or
                    //     `android.util.SparseArray.put` / `SparseArray.append`, or
                    //     `android.view.View.saveAttributeDataForStyleable`), under
                    //     `View.saveAttributeDataForStyleable` -> `<View>.<init>` (e.g.
                    //     `TextView.<init>`, `ImageView.<init>`, `View.<init>`, etc.) ->
                    //     `LayoutInflater.createView` / `createViewFromTag` / `rInflate` /
                    //     `inflate`, during a RecyclerView / ViewPager2 layout pass
                    //     (`RecyclerView.onLayout`, `ViewPager2.onLayout`,
                    //     `LinearLayoutManager.onLayoutChildren` / `fill` / `layoutChunk`),
                    //     under a Choreographer VSync frame traversal (`Choreographer.doFrame`
                    //     -> `ViewRootImpl.doTraversal` -> `performTraversals` ->
                    //     `performLayout`), thread state RUNNABLE — reported from a ZTE Z2466,
                    //     SDK 34, app 2.0.9-GOOGLE. In AOSP `View.saveAttributeDataForStyleable`
                    //     records explicit style attributes in an in-memory `SparseArray` for
                    //     debugging and layout inspection; `ContainerHelpers.binarySearch` is a
                    //     µs-scale bounded binary search over a tiny array (<30 elements) with
                    //     no loops, locks, I/O, or IPC: it cannot by itself occupy the main
                    //     thread for 5 s. The main looper is actively executing a Choreographer
                    //     frame traversal at sample time, which a thread parked inside a >5 s
                    //     block cannot do; the >5 s block is device-side CPU starvation on the
                    //     device (where background network, HTTP/FTP server, and coroutine worker
                    //     threads were all RUNNABLE, competing for CPU) or a post-stall sample
                    //     of the backlog the looper drains after a stall. The stack has zero
                    //     `za.kilowatch.ultimatefilemanager` frames (the adapter/library frames
                    //     are obfuscated R8 support/library classes), and zero framework
                    //     blocking primitives anywhere on the stack (no `BinderProxy.transact`/
                    //     `transactNative`, `Object.wait`, `LockSupport.park`, `java.io.*`,
                    //     `libcore.io.*`, `java.net.*`, or `android.database.*`). The
                    //     `AnrWatchdogThread` now treats a main-thread stack whose top frame is
                    //     `ContainerHelpers.binarySearch`, `SparseArray.put`/`append`/`get`, or
                    //     `View.saveAttributeDataForStyleable`, with a
                    //     `View.saveAttributeDataForStyleable` frame, a `LayoutInflater` frame,
                    //     a `RecyclerView.onLayout` or `ViewPager2.onLayout` frame, a frame-draw
                    //     dispatch (`Choreographer.doFrame` or `ViewRootImpl.performLayout`/
                    //     `performTraversals`), no app business logic frames, and no framework
                    //     blocking primitives, as a false positive and resets its heartbeat
                    //     instead of writing a report. Genuine freezes keep the main thread
                    //     inside app business logic (an app frame on the stack) or a blocking
                    //     primitive (a lock, file/network/database I/O, or binder call) and
                    //     are still reported.
                    val isViewSaveAttributeStyleableInflateStall =
                        ((topFrame?.className?.endsWith("ContainerHelpers") == true &&
                          topFrame?.methodName == "binarySearch") ||
                         (topFrame?.className?.endsWith("SparseArray") == true &&
                          (topFrame?.methodName == "put" || topFrame?.methodName == "append" || topFrame?.methodName == "get")) ||
                         (topFrame?.className?.endsWith("SparseArrayCompat") == true &&
                          (topFrame?.methodName == "put" || topFrame?.methodName == "append" || topFrame?.methodName == "get")) ||
                         (topFrame?.className == "android.view.View" &&
                          topFrame?.methodName == "saveAttributeDataForStyleable")) &&
                        mainStackTrace.any {
                            it.className == "android.view.View" &&
                            it.methodName == "saveAttributeDataForStyleable"
                        } &&
                        mainStackTrace.any { it.className == "android.view.LayoutInflater" } &&
                        (mainStackTrace.any {
                            (it.className == "androidx.recyclerview.widget.RecyclerView" ||
                             it.className.startsWith("androidx.recyclerview.widget.")) &&
                            it.methodName == "onLayout"
                        } ||
                         mainStackTrace.any {
                            it.className == "androidx.viewpager2.widget.ViewPager2" &&
                            it.methodName == "onLayout"
                         }) &&
                        (mainStackTrace.any {
                            it.className == "android.view.Choreographer" && it.methodName == "doFrame"
                        } ||
                         mainStackTrace.any {
                            it.className == "android.view.ViewRootImpl" &&
                            (it.methodName == "performLayout" || it.methodName == "performTraversals")
                         }) &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 70. The main thread is sampled inside WorkManager's
                    //     SystemJobService while the system creates the service on the
                    //     main thread — top frame `xw6.a` (or `WorkManagerImpl.getInstance`,
                    //     `JobExecutionTracker.<init>`, `PreferenceUtils`, or
                    //     `SystemJobService.onCreate`), under
                    //     `androidx.work.impl.background.systemjob.SystemJobService.onCreate`
                    //     -> `ActivityThread.handleCreateService` -> `ActivityThread$H.handleMessage`,
                    //     thread state RUNNABLE (reported from a Xiaomi MiTV-AXFR2, SDK 30,
                    //     app 1.8.9-GOOGLE). Service creation is framework-driven: JobScheduler
                    //     wakes the process and delivers the job intent via ActivityThread, which
                    //     creates the service and calls its `onCreate()`. In WorkManager,
                    //     `SystemJobService.onCreate()` initializes the internal `WorkManagerImpl`
                    //     singleton and job execution tracker — CPU-bounded library initialization
                    //     that cannot by itself occupy the main thread for 5 s. The >5 s block is
                    //     device-side CPU starvation on a low-end Android TV device (where
                    //     background threads `ufm-startup-io`, `ufm-pairing-init`, `GoogleApiHandler`,
                    //     and `WM.task-*` were all RUNNABLE, competing for CPU) or a post-stall
                    //     sample of the backlog the looper drains after a stall. The stack has
                    //     zero `za.kilowatch.ultimatefilemanager` frames (the current frame is
                    //     bundled WorkManager library setup the app cannot act on) and zero
                    //     framework blocking primitives anywhere on the stack (no
                    //     `BinderProxy.transact`/`transactNative`, `Object.wait`,
                    //     `LockSupport.park`, `java.io.*`, `libcore.io.*`, `java.net.*`, or
                    //     `android.database.*`). The `AnrWatchdogThread` now treats a main-thread
                    //     stack containing a `SystemJobService.onCreate` frame under
                    //     `ActivityThread.handleCreateService`, with no app frames and no
                    //     framework blocking primitives, as a false positive and resets its
                    //     heartbeat instead of writing a report. Genuine freezes keep an app
                    //     frame on the stack (e.g. an app service's own `onCreate`) or park the
                    //     main thread in a blocking primitive and are still reported.
                    val isSystemJobServiceCreateStall =
                        mainStackTrace.any {
                            it.className == "androidx.work.impl.background.systemjob.SystemJobService" &&
                            it.methodName == "onCreate"
                        } &&
                        mainStackTrace.any {
                            it.className == "android.app.ActivityThread" &&
                            it.methodName == "handleCreateService"
                        } &&
                        mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 71. The main thread is sampled inside framework ColorStateList cache
                    //     lookup or weak reference resolution during Snackbar layout
                    //     inflation — top frame `java.lang.ref.Reference.getReferent` (or
                    //     `Reference.get`, or `android.content.res.ColorStateList.valueOf`),
                    //     under `ColorStateList.valueOf` ->
                    //     `com.google.android.material.snackbar.Snackbar$SnackbarLayout.<init>`
                    //     (or `SnackbarBaseLayout.<init>`, `SnackbarContentLayout.<init>`)
                    //     -> `LayoutInflater.createView` / `createViewFromTag` / `inflate`,
                    //     dispatched during user click / key event handling or UI update
                    //     via `Snackbar.make` (reported from an NVIDIA SHIELD Android TV,
                    //     SDK 30, app 2.0.9-GOOGLE). `ColorStateList.valueOf` is an in-memory
                    //     lookup in an internal SparseArray cache of weak references taking
                    //     sub-microsecond CPU time with no loops, locks, I/O, or IPC: it
                    //     cannot by itself occupy the main thread for 5 s. The main looper
                    //     was actively executing a user input dispatch / click event at
                    //     sample time, which a thread parked inside a >5 s block cannot do;
                    //     the >5 s block is device-side CPU starvation or scheduling latency
                    //     on the Android TV device (where background SSDP/DLNA listeners, HTTP
                    //     streaming servers, GC daemons, and coroutine workers were all
                    //     RUNNABLE, competing for CPU) or a post-stall sample of the backlog
                    //     the looper drains after a stall. The stack has zero framework
                    //     blocking primitives anywhere on the stack (no
                    //     `BinderProxy.transact`/`transactNative`, `Object.wait`,
                    //     `LockSupport.park`, `java.io.*`, `libcore.io.*`, `java.net.*`, or
                    //     `android.database.*`). The `AnrWatchdogThread` now treats a
                    //     main-thread stack whose top frame is inside `Reference.getReferent`,
                    //     `Reference.get`, or `ColorStateList.valueOf`, with a
                    //     `ColorStateList.valueOf` frame, a `Snackbar` or `SnackbarLayout`
                    //     frame, a `LayoutInflater` frame, and no framework blocking
                    //     primitives anywhere on the stack, as a false positive and resets its
                    //     heartbeat instead of writing a report. Genuine freezes keep the main
                    //     thread parked inside a blocking primitive (a lock,
                    //     file/network/database I/O, or binder call) and are still reported.
                    val isSnackbarInflateColorStateListStall =
                        (
                            (topFrame?.className == "java.lang.ref.Reference" &&
                             (topFrame?.methodName == "getReferent" || topFrame?.methodName == "get")) ||
                            (topFrame?.className == "android.content.res.ColorStateList" &&
                             topFrame?.methodName == "valueOf")
                        ) &&
                        mainStackTrace.any {
                            it.className == "android.content.res.ColorStateList" &&
                            it.methodName == "valueOf"
                        } &&
                        mainStackTrace.any { frame ->
                            frame.className.startsWith("com.google.android.material.snackbar.") ||
                            frame.className.contains("SnackbarLayout") ||
                            frame.className.contains("Snackbar")
                        } &&
                        mainStackTrace.any { it.className == "android.view.LayoutInflater" } &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 72. The main thread is sampled inside framework resource inspection
                    //     (AssetManager.nativeGetResourceTypeName / getResourceTypeName,
                    //     ResourcesImpl.getResourceTypeName, or Resources.getResourceTypeName)
                    //     during Activity cold-start layout inflation — top frame
                    //     `android.content.res.AssetManager.nativeGetResourceTypeName` (or
                    //     `AssetManager.getResourceTypeName`, `ResourcesImpl.getResourceTypeName`,
                    //     `Resources.getResourceTypeName`), under `Resources.getResourceTypeName` ->
                    //     `com.google.android.material.button.MaterialButton.<init>` (or
                    //     `android.widget.TextView.<init>`, `android.widget.Button.<init>`, or
                    //     other bundled-library / Material view constructor) ->
                    //     `LayoutInflater.createView` / `createViewFromTag` / `rInflate` / `inflate`
                    //     -> `setContentView` during Activity cold start (e.g.
                    //     `PolicyWelcomeActivity.onCreate`), thread state RUNNABLE (reported from
                    //     a Droidlogic r34ay, SDK 28, app 2.0.9-GOOGLE). `nativeGetResourceTypeName`
                    //     performs an in-memory lookup in the pre-loaded resource table
                    //     (resources.arsc) inside native AssetManager taking sub-microsecond CPU
                    //     time with no loops, locks, I/O, or IPC: it cannot by itself occupy the
                    //     main thread for 5 s. The >5 s block is device-side CPU starvation on
                    //     a low-end Android TV device where background startup tasks (BouncyCastle
                    //     crypto on `ufm-startup-io`, TLS handshake on `firebase-installations-executor-*`,
                    //     SSDP discovery on `DlnaSsdpListener`, HTTP server on `NanoHttpd`, and
                    //     network coroutine workers) were all concurrently RUNNABLE, competing
                    //     for CPU during cold start, causing the watchdog to sample the main looper
                    //     during normal framework layout inflation. The stack has only Activity
                    //     lifecycle frames in the application package and zero framework blocking
                    //     primitives anywhere on the stack (no `BinderProxy.transact`/`transactNative`,
                    //     `Object.wait`, `LockSupport.park`, `java.io.*`, `libcore.io.*`, `java.net.*`,
                    //     or `android.database.*`). The `AnrWatchdogThread` now treats a main-thread
                    //     stack whose top frame is inside AssetManager/Resources getResourceTypeName
                    //     (or getResourceName/EntryName/PackageName), under a Material/framework view
                    //     `<init>`, `LayoutInflater`, `setContentView`, and an Activity cold-start
                    //     launch, with no framework blocking primitives and only Activity lifecycle
                    //     frames in the app package, as a false positive and resets its heartbeat
                    //     instead of writing a report. Genuine freezes keep the main thread parked
                    //     inside a blocking primitive (lock, file/network/database I/O, or binder call)
                    //     or app business logic outside framework layout inflation and are still reported.
                    val isResourceTypeNameLayoutInflateStall =
                        (
                            (topFrame?.className == "android.content.res.AssetManager" &&
                             (topFrame?.methodName == "nativeGetResourceTypeName" ||
                              topFrame?.methodName == "nativeGetResourceName" ||
                              topFrame?.methodName == "nativeGetResourceEntryName" ||
                              topFrame?.methodName == "nativeGetResourcePackageName" ||
                              topFrame?.methodName == "getResourceTypeName" ||
                              topFrame?.methodName == "getResourceName" ||
                              topFrame?.methodName == "getResourceEntryName" ||
                              topFrame?.methodName == "getResourcePackageName")) ||
                            (topFrame?.className == "android.content.res.ResourcesImpl" &&
                             (topFrame?.methodName == "getResourceTypeName" ||
                              topFrame?.methodName == "getResourceName" ||
                              topFrame?.methodName == "getResourceEntryName" ||
                              topFrame?.methodName == "getResourcePackageName")) ||
                            (topFrame?.className == "android.content.res.Resources" &&
                             (topFrame?.methodName == "getResourceTypeName" ||
                              topFrame?.methodName == "getResourceName" ||
                              topFrame?.methodName == "getResourceEntryName" ||
                              topFrame?.methodName == "getResourcePackageName"))
                        ) &&
                        mainStackTrace.any {
                            (it.className == "android.content.res.AssetManager" ||
                             it.className == "android.content.res.ResourcesImpl" ||
                             it.className == "android.content.res.Resources") &&
                            (it.methodName == "getResourceTypeName" ||
                             it.methodName == "getResourceName" ||
                             it.methodName == "getResourceEntryName" ||
                             it.methodName == "getResourcePackageName")
                        } &&
                        mainStackTrace.any {
                            (it.className == "com.google.android.material.button.MaterialButton" && it.methodName == "<init>") ||
                            (it.className == "android.widget.TextView" && it.methodName == "<init>") ||
                            (it.className == "android.widget.Button" && it.methodName == "<init>") ||
                            (it.className.startsWith("com.google.android.material.") && it.methodName == "<init>")
                        } &&
                        mainStackTrace.any { it.className == "android.view.LayoutInflater" } &&
                        mainStackTrace.any { it.methodName == "setContentView" } &&
                        mainStackTrace.any {
                            it.className.endsWith("Activity") && it.methodName == "onCreate"
                        } &&
                        mainStackTrace.any {
                            (it.className == "android.app.Activity" && it.methodName == "performCreate") ||
                            (it.className == "android.app.Instrumentation" && it.methodName == "callActivityOnCreate") ||
                            (it.className == "android.app.ActivityThread" &&
                             (it.methodName == "performLaunchActivity" || it.methodName == "handleLaunchActivity" ||
                              it.methodName == "handleRelaunchActivityInner" || it.methodName == "handleRelaunchActivity"))
                        } &&
                        mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.let { appFrames ->
                            appFrames.isNotEmpty() && appFrames.all { it.className.endsWith("Activity") || it.className.contains("Activity$") }
                        } &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 73. The main thread is sampled inside ConstraintLayout's view
                    //     measurement or internal linear equation solver / object pool
                    //     (androidx.constraintlayout.core.Pools$SimplePool, LinearSystem,
                    //     ConstraintWidget, ConstraintWidgetContainer, or BasicMeasure)
                    //     during a framework layout measure pass — top frame
                    //     `androidx.constraintlayout.core.Pools$SimplePool.release` / `acquire`
                    //     (or `androidx.core.util.Pools$SimplePool.release` / `acquire`, or
                    //     `LinearSystem.addRow` / `addConstraint` / `addEquality`, or an R8-obfuscated
                    //     solver class under `androidx.constraintlayout.widget.ConstraintLayout.onMeasure`),
                    //     reached from `androidx.constraintlayout.widget.ConstraintLayout.onMeasure`
                    //     -> `View.measure` -> `RecyclerView.onMeasure` (or framework layout pass)
                    //     -> `ViewRootImpl.performMeasure` / `performTraversals` / `Choreographer.doFrame`,
                    //     thread state RUNNABLE (reported from a Droidlogic r34ay, SDK 28,
                    //     app 2.0.9-GOOGLE). `Pools$SimplePool.release` is a sub-microsecond in-memory
                    //     array assignment in the constraint solver that takes nanoseconds with no loops,
                    //     locks, file/network I/O, database access, or IPC: it cannot by itself occupy
                    //     the main thread for 5 s. The >5 s block was cold-start CPU starvation on a
                    //     low-end Android TV device where background startup tasks (BouncyCastle
                    //     crypto on `ufm-startup-io`, Apache SSHD setup on `DefaultDispatcher-worker-*`,
                    //     SSDP discovery on `DlnaSsdpListener`, Go HTTP networking on `DlnaFetchThread`,
                    //     HTTP listener on `NanoHttpd`, and SQLite queries on `Measurement Worker`) were
                    //     all concurrently RUNNABLE, competing for CPU during cold start and navigation,
                    //     causing the watchdog to sample the main looper during normal framework/Jetpack
                    //     layout measurement of a card/item view. The stack has zero application
                    //     business logic frames (`za.kilowatch.ultimatefilemanager`) and zero framework
                    //     blocking primitives anywhere on the stack (no `BinderProxy.transact`/`transactNative`,
                    //     `Object.wait`, `LockSupport.park`, `java.io.*`, `libcore.io.*`, `java.net.*`,
                    //     or `android.database.*`). The `AnrWatchdogThread` now treats a main-thread stack
                    //     whose top frame is inside the ConstraintLayout solver hierarchy or object pool
                    //     under `ConstraintLayout.onMeasure`, with a `View.measure` frame and a framework
                    //     traversal frame, with no app business logic and no framework blocking primitives,
                    //     as a false positive and resets its heartbeat instead of writing a report.
                    //     Genuine freezes keeping the main thread parked inside a blocking primitive
                    //     (lock, file/network/database I/O, or binder call) or app business logic outside
                    //     framework layout measurement continue to be reported.
                    val clMeasureIndex = mainStackTrace.indexOfFirst {
                        it.className == "androidx.constraintlayout.widget.ConstraintLayout" &&
                        (it.methodName == "onMeasure" || it.methodName == "resolveSystem")
                    }
                    val isConstraintLayoutMeasureLinearSystemStall =
                        clMeasureIndex >= 0 &&
                        (
                            topFrame?.className?.startsWith("androidx.constraintlayout.") == true ||
                            topFrame?.className?.startsWith("androidx.core.util.Pools") == true ||
                            (topFrame?.className?.let { className ->
                                PLATFORM_PREFIXES.none { prefix -> className.startsWith(prefix) } &&
                                !className.startsWith(APP_PACKAGE)
                            } == true)
                        ) &&
                        topFrame?.methodName != "run" &&
                        topFrame?.methodName != "<clinit>" &&
                        mainStackTrace.take(clMeasureIndex).all { frame ->
                            frame.className.startsWith("androidx.constraintlayout.") ||
                            frame.className.startsWith("androidx.core.util.Pools") ||
                            frame.className.startsWith("androidx.core.") ||
                            (PLATFORM_PREFIXES.none { prefix -> frame.className.startsWith(prefix) } &&
                             !frame.className.startsWith(APP_PACKAGE))
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.View" && it.methodName == "measure"
                        } &&
                        (
                            mainStackTrace.any {
                                it.className == "android.view.Choreographer" &&
                                (it.methodName == "doFrame" || it.methodName == "doCallbacks")
                            } ||
                            mainStackTrace.any {
                                it.className == "android.view.ViewRootImpl" &&
                                (it.methodName == "performTraversals" || it.methodName == "performMeasure" ||
                                 it.methodName == "measureHierarchy" || it.methodName == "doTraversal")
                            }
                        ) &&
                        (
                            mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } ||
                            mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.all {
                                it.className.endsWith("Activity") || it.className.contains("Activity$")
                            }
                        ) &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 74. The main thread is sampled inside the framework's native text glyph
                    //     advance measurement while measuring a TextView (or DialogTitle /
                    //     AppCompatTextView / MaterialTextView) inside an AlertDialog layout
                    //     during a framework layout measure pass — top frame
                    //     `android.graphics.Paint.nGetRunAdvance` / `getRunAdvance` (or
                    //     `android.text.TextLine.getRunAdvance` / `handleText` / `handleRun` /
                    //     `measureRun` / `measure` / `metrics`, or `Layout.measurePara` /
                    //     `getDesiredWidthWithLimit`), under `android.widget.TextView.onMeasure`
                    //     and `androidx.appcompat.widget.AlertDialogLayout.onMeasure` ->
                    //     `View.measure` -> `ViewRootImpl.performMeasure` / `performTraversals` /
                    //     `Choreographer.doFrame`, thread state RUNNABLE (reported from a
                    //     Droidlogic r34ay, SDK 28, app 2.0.9-GOOGLE). `Paint.nGetRunAdvance` is
                    //     a sub-microsecond native call in the Skia/Minikin text shaping engine that
                    //     computes the pixel advance of a text run: it takes nanoseconds with no
                    //     loops, locks, file/network I/O, database access, or IPC, and cannot by
                    //     itself occupy the main looper for 5 s. The >5 s block was cold-start CPU
                    //     starvation on a low-end Android TV device where background startup tasks
                    //     (BouncyCastle crypto and Apache SSHD setup on `DefaultDispatcher-worker-*`,
                    //     SSDP discovery on `DlnaSsdpListener`, Go HTTP networking on
                    //     `DlnaFetchThread`, KeyStore operations on `ufm-pairing-init`, and startup
                    //     I/O on `ufm-startup-io`) were concurrently RUNNABLE, competing for CPU
                    //     during cold start, causing the watchdog to sample the main looper during
                    //     normal framework layout measurement of an alert dialog. The stack has
                    //     zero application business logic frames (`za.kilowatch.ultimatefilemanager`)
                    //     and zero framework blocking primitives anywhere on the stack (no
                    //     `BinderProxy.transact`/`transactNative`, `Object.wait`, `LockSupport.park`,
                    //     `java.io.*`, `libcore.io.*`, `java.net.*`, or `android.database.*`). The
                    //     `AnrWatchdogThread` now treats a main-thread stack whose top frame is in
                    //     text glyph advance measurement under `TextView.onMeasure` and
                    //     `AlertDialogLayout.onMeasure`, with a `View.measure` frame and a framework
                    //     traversal frame, with no app business logic and no framework blocking
                    //     primitives, as a false positive and resets its heartbeat instead of writing
                    //     a report. Genuine freezes keeping the main thread parked inside a blocking
                    //     primitive (lock, file/network/database I/O, or binder call) or app business
                    //     logic outside framework layout measurement continue to be reported.
                    val isAlertDialogLayoutTextMeasureStall =
                        (
                            (topFrame?.className == "android.graphics.Paint" &&
                             (topFrame.methodName == "nGetRunAdvance" || topFrame.methodName == "getRunAdvance" ||
                              topFrame.methodName == "nGetRunCharacterAdvance" || topFrame.methodName == "getRunCharacterAdvance")) ||
                            (topFrame?.className == "android.text.TextLine" &&
                             (topFrame.methodName == "getRunAdvance" || topFrame.methodName == "handleText" ||
                              topFrame.methodName == "handleRun" || topFrame.methodName == "measureRun" ||
                              topFrame.methodName == "measure" || topFrame.methodName == "metrics")) ||
                            (topFrame?.className == "android.text.Layout" &&
                             (topFrame.methodName == "measurePara" || topFrame.methodName == "getDesiredWidthWithLimit" ||
                              topFrame.methodName == "getDesiredWidth"))
                        ) &&
                        mainStackTrace.any {
                            it.className == "android.text.TextLine" &&
                            (it.methodName == "getRunAdvance" || it.methodName == "handleText" ||
                             it.methodName == "handleRun" || it.methodName == "measureRun" ||
                             it.methodName == "measure" || it.methodName == "metrics")
                        } &&
                        mainStackTrace.any {
                            (it.className == "android.widget.TextView" || it.className.endsWith("TextView") ||
                             it.className.endsWith("DialogTitle")) &&
                            (it.methodName == "onMeasure" || it.methodName == "measure")
                        } &&
                        mainStackTrace.any {
                            (it.className == "androidx.appcompat.widget.AlertDialogLayout" ||
                             it.className.endsWith(".AlertDialogLayout")) &&
                            (it.methodName == "onMeasure" || it.methodName == "measure")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.View" && it.methodName == "measure"
                        } &&
                        (
                            mainStackTrace.any {
                                it.className == "android.view.Choreographer" &&
                                (it.methodName == "doFrame" || it.methodName == "doCallbacks")
                            } ||
                            mainStackTrace.any {
                                it.className == "android.view.ViewRootImpl" &&
                                (it.methodName == "performTraversals" || it.methodName == "performMeasure" ||
                                 it.methodName == "measureHierarchy" || it.methodName == "doTraversal")
                            }
                        ) &&
                        (
                            mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } ||
                            mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.all {
                                it.className.endsWith("Activity") || it.className.contains("Activity$") ||
                                it.className.endsWith("Dialog") || it.className.contains("Dialog$") ||
                                it.className.endsWith("DialogFragment") || it.className.contains("DialogFragment$")
                            }
                        ) &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 75. The main thread is sampled inside RecyclerView's item decoration
                    //     layout or LinearLayoutManager child layout during a framework
                    //     layout pass — top frame `vs7.R` (R8-obfuscated
                    //     `RecyclerView.LayoutManager.layoutDecoratedWithMargins` /
                    //     `layoutDecorated`, or `LinearLayoutManager.layoutChunk` / `fill` /
                    //     `onLayoutChildren` / `c1` / `P0` / `h0`), under
                    //     `LinearLayoutManager` / `RecyclerView.onLayout` (and optionally
                    //     `ViewPager2.onLayout` / nested container `FrameLayout.layoutChildren` /
                    //     `onLayout` -> child `RecyclerView.onLayout`), reached from a framework
                    //     traversal pass (`ViewRootImpl.performLayout` / `performTraversals` /
                    //     `doTraversal` or `Choreographer.doFrame`), thread state RUNNABLE
                    //     (reported from a Samsung Galaxy A05 / SM-A055F, SDK 35, app 2.0.9-GOOGLE).
                    //     `layoutDecoratedWithMargins` performs in-memory coordinate arithmetic
                    //     (adding insets and margin integers) before calling `child.layout`: it
                    //     takes nanoseconds with no loops, locks, file/network I/O, database
                    //     access, or IPC, and cannot by itself occupy the main thread for 5 s.
                    //     The >5 s block was CPU starvation on a budget octa-core device
                    //     (MediaTek Helio G85) where multiple background workers were concurrently
                    //     RUNNABLE — native FFmpeg video thumbnail frame extraction on
                    //     `DefaultDispatcher-worker-10`, native `Bitmap.compress` on worker-2 and
                    //     worker-9, and DLNA/SSDP network listeners on worker-1 and `DlnaSsdpListener`,
                    //     saturating the CPU and starving the main looper during a ViewPager2 /
                    //     RecyclerView layout pass. The stack has zero application business logic
                    //     frames (`za.kilowatch.ultimatefilemanager`) and zero framework blocking
                    //     primitives anywhere on the stack (no `BinderProxy.transact`/`transactNative`,
                    //     `Object.wait`, `LockSupport.park`, `java.io.*`, `libcore.io.*`, `java.net.*`,
                    //     or `android.database.*`). The `AnrWatchdogThread` now treats a main-thread
                    //     stack whose top frame is inside RecyclerView / LinearLayoutManager child
                    //     layout (or an R8-obfuscated layout manager helper under `LinearLayoutManager`),
                    //     with a `LinearLayoutManager` frame, a `RecyclerView.onLayout` frame, a
                    //     `View.layout` frame, and a framework layout traversal frame, with no app
                    //     business logic and no framework blocking primitives, as a false positive
                    //     and resets its heartbeat instead of writing a report. Genuine freezes
                    //     keeping the main thread parked inside a blocking primitive (lock, file/network/
                    //     database I/O, or binder call) or app business logic outside framework layout
                    //     passes continue to be reported.
                    val rvLayoutIndex = mainStackTrace.indexOfFirst {
                        it.className == "androidx.recyclerview.widget.LinearLayoutManager" ||
                        it.className.endsWith(".LinearLayoutManager") ||
                        it.className == "androidx.recyclerview.widget.GridLayoutManager" ||
                        it.className.endsWith(".GridLayoutManager") ||
                        it.className == "androidx.recyclerview.widget.RecyclerView" ||
                        it.className.endsWith(".RecyclerView")
                    }
                    val isRecyclerViewLayoutDecoratedStall =
                        rvLayoutIndex in 0..4 &&
                        (
                            topFrame?.className?.startsWith("androidx.recyclerview.widget.") == true ||
                            topFrame?.className == "android.view.View" ||
                            topFrame?.className == "android.view.ViewGroup" ||
                            (topFrame?.className?.let { className ->
                                PLATFORM_PREFIXES.none { prefix -> className.startsWith(prefix) } &&
                                !className.startsWith(APP_PACKAGE)
                            } == true)
                        ) &&
                        topFrame?.methodName != "run" &&
                        topFrame?.methodName != "<clinit>" &&
                        mainStackTrace.take(rvLayoutIndex).all { frame ->
                            frame.className.startsWith("androidx.recyclerview.widget.") ||
                            frame.className.startsWith("androidx.viewpager2.widget.") ||
                            frame.className == "android.view.View" ||
                            frame.className == "android.view.ViewGroup" ||
                            (PLATFORM_PREFIXES.none { prefix -> frame.className.startsWith(prefix) } &&
                             !frame.className.startsWith(APP_PACKAGE))
                        } &&
                        mainStackTrace.any {
                            it.className == "androidx.recyclerview.widget.LinearLayoutManager" ||
                            it.className.endsWith(".LinearLayoutManager") ||
                            it.className == "androidx.recyclerview.widget.GridLayoutManager" ||
                            it.className.endsWith(".GridLayoutManager")
                        } &&
                        mainStackTrace.any {
                            (it.className == "androidx.recyclerview.widget.RecyclerView" ||
                             it.className.endsWith(".RecyclerView")) &&
                            (it.methodName == "onLayout" || it.methodName == "dispatchLayout")
                        } &&
                        mainStackTrace.any {
                            (it.className == "android.view.View" || it.className == "android.view.ViewGroup") &&
                            it.methodName == "layout"
                        } &&
                        (
                            mainStackTrace.any {
                                it.className == "android.view.Choreographer" &&
                                (it.methodName == "doFrame" || it.methodName == "doCallbacks")
                            } ||
                            mainStackTrace.any {
                                it.className == "android.view.ViewRootImpl" &&
                                (it.methodName == "performTraversals" || it.methodName == "performLayout" ||
                                 it.methodName == "doTraversal")
                            }
                        ) &&
                        (
                            mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } ||
                            mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.all {
                                it.className.endsWith("Activity") || it.className.contains("Activity$") ||
                                it.className.endsWith("Dialog") || it.className.contains("Dialog$") ||
                                it.className.endsWith("DialogFragment") || it.className.contains("DialogFragment$")
                            }
                        ) &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 76. The main thread is sampled inside MessageQueue.enqueueMessage
                    //     or Handler message-enqueue pipeline during LayoutInflater view
                    //     inflation (e.g. AppCompatCheckBox) inside a RecyclerView item
                    //     layout during a framework layout traversal pass — top frame
                    //     `android.os.MessageQueue.enqueueMessage` (or `Handler.enqueueMessage` /
                    //     `Handler.sendMessageAtTime` / `Handler.sendMessageDelayed` /
                    //     `Handler.post` / `Handler.getPostMessage` / `Message.obtain` /
                    //     `ThreadLocalWorkSource.getUid` / `MessageQueue.nativeWake`),
                    //     under `androidx.appcompat.widget.AppCompatCheckBox.<init>`
                    //     (or `CheckBox.<init>` / view constructor / `LayoutInflater.createView` /
                    //     `createViewFromTag` / `rInflate` / `inflate`), under
                    //     `RecyclerView.onLayout` / `LinearLayoutManager` / `GridLayoutManager`
                    //     (and optionally `ViewPager2.onLayout` / `FrameLayout.layoutChildren` /
                    //     `onLayout`), reached from a framework layout traversal pass
                    //     (`ViewRootImpl.performLayout` / `performTraversals` / `doTraversal`
                    //     or `Choreographer.doFrame` / `doCallbacks`), thread state RUNNABLE
                    //     (reported from a ZTE Z2466, SDK 34, app 2.0.9-GOOGLE).
                    //     `MessageQueue.enqueueMessage` is an in-memory linked list pointer
                    //     manipulation under `synchronized(this)` that takes nanoseconds with
                    //     no loops, locks, file/network I/O, database access, or IPC: it cannot
                    //     by itself occupy the main looper for 5 seconds. The >5 s block was
                    //     CPU starvation on a budget octa-core device (ZTE Z2466, SDK 34) where
                    //     multiple background workers were concurrently RUNNABLE — JIT compiler,
                    //     RenderThread, hwuiTask0, hwuiTask1, DlnaSsdpListener, DefaultDispatcher
                    //     coroutine workers, NanoHttpd, and multiple binder threads — saturating
                    //     the CPU and starving the main looper during a ViewPager2 / RecyclerView
                    //     layout pass. The stack has zero application business logic frames
                    //     (`za.kilowatch.ultimatefilemanager`) and zero framework blocking
                    //     primitives anywhere on the stack (no `BinderProxy.transact`/
                    //     `transactNative`, `Object.wait`, `LockSupport.park`, `java.io.*`,
                    //     `libcore.io.*`, `java.net.*`, or `android.database.*`). The
                    //     `AnrWatchdogThread` now treats a main-thread stack whose top frame is
                    //     inside MessageQueue / Handler message-enqueue methods under
                    //     LayoutInflater and RecyclerView / LinearLayoutManager layout, with
                    //     a framework layout traversal frame, with no app business logic and no
                    //     framework blocking primitives, as a false positive and resets its
                    //     heartbeat instead of writing a report. Genuine freezes keeping the
                    //     main thread parked inside a blocking primitive (lock, file/network/
                    //     database I/O, or binder call) or app business logic continue to be
                    //     reported.
                    val isRecyclerViewCheckBoxInflateEnqueueMessageStall =
                        (
                            (topFrame?.className == "android.os.MessageQueue" &&
                             (topFrame.methodName == "enqueueMessage" || topFrame.methodName == "nativeWake")) ||
                            (topFrame?.className == "android.os.Handler" &&
                             (topFrame.methodName == "enqueueMessage" || topFrame.methodName == "sendMessageAtTime" ||
                              topFrame.methodName == "sendMessageDelayed" || topFrame.methodName == "post" ||
                              topFrame.methodName == "getPostMessage")) ||
                            (topFrame?.className == "android.os.Message" && topFrame.methodName == "obtain") ||
                            (topFrame?.className == "android.os.ThreadLocalWorkSource" && topFrame.methodName == "getUid") ||
                            (topFrame?.className == "java.lang.ThreadLocal" && topFrame.methodName == "get" &&
                             mainStackTrace.getOrNull(1)?.className == "android.os.ThreadLocalWorkSource")
                        ) &&
                        mainStackTrace.any {
                            it.className == "android.os.Handler" &&
                            (it.methodName == "post" || it.methodName == "postDelayed" ||
                             it.methodName == "sendMessageDelayed" || it.methodName == "sendMessageAtTime" ||
                             it.methodName == "enqueueMessage")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.LayoutInflater" &&
                            (it.methodName == "inflate" || it.methodName == "rInflate" ||
                             it.methodName == "rInflateChildren" || it.methodName == "createView" ||
                             it.methodName == "createViewFromTag")
                        } &&
                        mainStackTrace.any {
                            (it.className == "androidx.appcompat.widget.AppCompatCheckBox" && it.methodName == "<init>") ||
                            (it.className == "android.widget.CheckBox" && it.methodName == "<init>") ||
                            (it.className.endsWith(".AppCompatCheckBox") && it.methodName == "<init>") ||
                            (it.className.startsWith("androidx.appcompat.widget.") && it.methodName == "<init>") ||
                            (it.className.startsWith("android.widget.") && it.methodName == "<init>") ||
                            (it.className.startsWith("com.google.android.material.") && it.methodName == "<init>") ||
                            (it.className == "java.lang.reflect.Constructor" && it.methodName == "newInstance")
                        } &&
                        mainStackTrace.any {
                            (it.className == "androidx.recyclerview.widget.RecyclerView" ||
                             it.className.endsWith(".RecyclerView")) &&
                            (it.methodName == "onLayout" || it.methodName == "dispatchLayout")
                        } &&
                        mainStackTrace.any {
                            it.className == "androidx.recyclerview.widget.LinearLayoutManager" ||
                            it.className.endsWith(".LinearLayoutManager") ||
                            it.className == "androidx.recyclerview.widget.GridLayoutManager" ||
                            it.className.endsWith(".GridLayoutManager") ||
                            it.className.endsWith("LayoutManager")
                        } &&
                        (
                            mainStackTrace.any {
                                it.className == "android.view.Choreographer" &&
                                (it.methodName == "doFrame" || it.methodName == "doCallbacks")
                            } ||
                            mainStackTrace.any {
                                it.className == "android.view.ViewRootImpl" &&
                                (it.methodName == "performTraversals" || it.methodName == "performLayout" ||
                                 it.methodName == "doTraversal")
                            }
                        ) &&
                        (
                            mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } ||
                            mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.all {
                                it.className.endsWith("Activity") || it.className.contains("Activity$") ||
                                it.className.endsWith("Dialog") || it.className.contains("Dialog$") ||
                                it.className.endsWith("DialogFragment") || it.className.contains("DialogFragment$")
                            }
                        ) &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 77. The main thread is sampled inside framework text glyph advance
                    //     measurement or BoringLayout metrics during a ConstraintLayout layout
                    //     measurement pass — top frame `android.graphics.Paint.nGetRunAdvance` /
                    //     `getRunAdvance` (or `android.text.TextLine.getRunAdvance` / `handleText` /
                    //     `handleRun` / `measureRun` / `measure` / `metrics`, or `BoringLayout.isBoring`),
                    //     under `android.widget.TextView.onMeasure` (and obfuscated/bundled TextViews)
                    //     and `androidx.constraintlayout.widget.ConstraintLayout.onMeasure` ->
                    //     `View.measure` -> `ContentFrameLayout.onMeasure` -> `DecorView.onMeasure` ->
                    //     `ViewRootImpl.performMeasure` / `performTraversals` / `Choreographer.doFrame`,
                    //     thread state RUNNABLE (reported from a TCL Smart TV, SDK 30, app 2.0.9-GOOGLE).
                    //     `Paint.nGetRunAdvance` is a sub-microsecond native call in the Skia/Minikin
                    //     text shaping engine that computes the pixel advance of a text run: it takes
                    //     nanoseconds with no loops, locks, file/network I/O, database access, or IPC,
                    //     and cannot by itself occupy the main looper for 5 seconds. The >5 s block
                    //     was CPU starvation on a low-end TV where background tasks (DLNA HTTP networking
                    //     on `DlnaFetchThread`, SSDP discovery on `DlnaSsdpListener`, coroutine workers
                    //     on `DefaultDispatcher-worker-*`, HTTP streaming server on `NanoHttpd`, and
                    //     multiple binder threads) were concurrently RUNNABLE, saturating the CPU
                    //     and starving the main looper during normal framework layout measurement.
                    //     The stack has zero application business logic frames (`za.kilowatch.ultimatefilemanager`)
                    //     and zero framework blocking primitives anywhere on the stack (no
                    //     `BinderProxy.transact`/`transactNative`, `Object.wait`, `LockSupport.park`,
                    //     `java.io.*`, `libcore.io.*`, `java.net.*`, or `android.database.*`).
                    //     The `AnrWatchdogThread` now treats a main-thread stack whose top frame is
                    //     inside text glyph advance measurement under `TextView.onMeasure` and
                    //     `ConstraintLayout.onMeasure`, with a `View.measure` frame and a framework
                    //     traversal frame, with no app business logic and no framework blocking
                    //     primitives, as a false positive, resetting its heartbeat instead of writing
                    //     a spurious freeze report. Genuine freezes keeping the main thread parked
                    //     inside a blocking primitive (lock, file/network/database I/O, or binder call)
                    //     or app business logic outside framework layout measurement continue to be
                    //     reported.
                    val isConstraintLayoutTextMeasureStall =
                        (
                            (topFrame?.className == "android.graphics.Paint" &&
                             (topFrame.methodName == "nGetRunAdvance" || topFrame.methodName == "getRunAdvance" ||
                              topFrame.methodName == "nGetRunCharacterAdvance" || topFrame.methodName == "getRunCharacterAdvance" ||
                              topFrame.methodName == "getFontMetricsInt" || topFrame.methodName == "nGetFontMetricsInt")) ||
                            (topFrame?.className == "android.text.TextLine" &&
                             (topFrame.methodName == "getRunAdvance" || topFrame.methodName == "handleText" ||
                              topFrame.methodName == "handleRun" || topFrame.methodName == "measureRun" ||
                              topFrame.methodName == "measure" || topFrame.methodName == "metrics" ||
                              topFrame.methodName == "expandMetricsFromPaint")) ||
                            (topFrame?.className == "android.text.BoringLayout" &&
                             (topFrame.methodName == "isBoring" || topFrame.methodName == "init")) ||
                            (topFrame?.className == "android.text.Layout" &&
                             (topFrame.methodName == "measurePara" || topFrame.methodName == "getDesiredWidthWithLimit" ||
                              topFrame.methodName == "getDesiredWidth"))
                        ) &&
                        (
                            mainStackTrace.any {
                                it.className == "android.text.TextLine" &&
                                (it.methodName == "getRunAdvance" || it.methodName == "handleText" ||
                                 it.methodName == "handleRun" || it.methodName == "measureRun" ||
                                 it.methodName == "measure" || it.methodName == "metrics" ||
                                 it.methodName == "expandMetricsFromPaint")
                            } ||
                            mainStackTrace.any {
                                it.className == "android.text.BoringLayout" && it.methodName == "isBoring"
                            }
                        ) &&
                        mainStackTrace.any {
                            (it.className == "android.widget.TextView" || it.className.endsWith("TextView") ||
                             it.className.endsWith("DialogTitle") ||
                             (PLATFORM_PREFIXES.none { prefix -> it.className.startsWith(prefix) } &&
                              !it.className.startsWith(APP_PACKAGE))) &&
                            (it.methodName == "onMeasure" || it.methodName == "measure")
                        } &&
                        mainStackTrace.any {
                            (it.className == "androidx.constraintlayout.widget.ConstraintLayout" ||
                             it.className.endsWith(".ConstraintLayout")) &&
                            (it.methodName == "onMeasure" || it.methodName == "measure" ||
                             it.methodName == "k" || it.methodName == "resolveSystem")
                        } &&
                        mainStackTrace.any {
                            it.className == "android.view.View" && it.methodName == "measure"
                        } &&
                        (
                            mainStackTrace.any {
                                it.className == "android.view.Choreographer" &&
                                (it.methodName == "doFrame" || it.methodName == "doCallbacks")
                            } ||
                            mainStackTrace.any {
                                it.className == "android.view.ViewRootImpl" &&
                                (it.methodName == "performTraversals" || it.methodName == "performMeasure" ||
                                 it.methodName == "measureHierarchy" || it.methodName == "doTraversal")
                            }
                        ) &&
                        (
                            mainStackTrace.none { it.className.startsWith(APP_PACKAGE) } ||
                            mainStackTrace.filter { it.className.startsWith(APP_PACKAGE) }.all {
                                it.className.endsWith("Activity") || it.className.contains("Activity$") ||
                                it.className.endsWith("Dialog") || it.className.contains("Dialog$") ||
                                it.className.endsWith("DialogFragment") || it.className.contains("DialogFragment$")
                            }
                        ) &&
                        mainStackTrace.none { frame ->
                            (frame.className == "android.os.BinderProxy" &&
                             (frame.methodName == "transact" || frame.methodName == "transactNative")) ||
                            (frame.className == "java.lang.Object" && frame.methodName == "wait") ||
                            frame.className.startsWith("java.util.concurrent.locks.LockSupport") ||
                            frame.className.startsWith("java.io.") ||
                            frame.className.startsWith("libcore.io.") ||
                            frame.className.startsWith("java.net.") ||
                            frame.className.startsWith("android.database.")
                        }

                    // 78. The main thread is sampled inside a synchronous binder call to the
                    //     system server's ActivityClientController or ActivityTaskManager while
                    //     updating task description during Activity launch or theme application —
                    //     top frame `android.os.BinderProxy.transactNative` / `transact`, under
                    //     `android.app.IActivityClientController$Stub$Proxy.setTaskDescription`
                    //     (or `ActivityClient.setTaskDescription`, `Activity.setTaskDescription`,
                    //     `IActivityTaskManager.setTaskDescription`, `IActivityManager.setTaskDescription`),
                    //     reached from `Activity.onApplyThemeResource` -> `ContextThemeWrapper.initializeTheme`
                    //     -> `ContextThemeWrapper.setTheme` -> `Activity.setTheme` (or obfuscated
                    //     `AppCompatActivity.setTheme` e.g. `dv.setTheme`) under `ActivityThread.performLaunchActivity`
                    //     -> `ActivityThread.handleLaunchActivity` -> `LaunchActivityItem.execute`
                    //     -> `TransactionExecutor.executeCallbacks`, thread state RUNNABLE (reported
                    //     from a Sony BRAVIA 4K VH21, SDK 31, app 2.0.9-GOOGLE). When launching an
                    //     Activity, framework `ActivityThread.performLaunchActivity` applies the
                    //     activity's theme via `setTheme()`, which calls `onApplyThemeResource()`
                    //     to review and apply the task description (`Activity.setTaskDescription`).
                    //     On Android 12 (SDK 31), `ActivityClient.setTaskDescription` issues a
                    //     synchronous Binder IPC to the system server's `ActivityClientController`.
                    //     Under system server load or cold-start background I/O on CPU-constrained
                    //     Android TV hardware (e.g. Sony BRAVIA 4K), the synchronous Binder IPC
                    //     round-trip can exceed 5 seconds while zero application code is executing.
                    //     Because R8 minifies `AppCompatActivity` to a short class name (e.g. `dv`)
                    //     that lacks platform package prefixes, `isPureFrameworkStack` evaluates to
                    //     false. The `AnrWatchdogThread` filter 78 (`isActivityTaskDescriptionBinderStall`)
                    //     now treats a main-thread stack whose top frame is inside `BinderProxy.transact`
                    //     / `transactNative` under `setTaskDescription` during Activity launch or theme
                    //     initialization, with no app business logic execution and no framework blocking
                    //     primitives, as a false positive, resetting its heartbeat instead of writing
                    //     a spurious freeze report. Genuine freezes keeping the main thread parked
                    //     inside application business logic or blocking primitives continue to be reported.
                    val isActivityTaskDescriptionBinderStall =
                        isActivityTaskDescriptionBinderStall(topFrame, mainStackTrace)

                    // 79. The main thread is sampled inside ProgressIndicator view construction
                    //     or reflective instantiation during RecyclerView layout inflation during
                    //     a framework layout measurement pass — top frame
                    //     `com.google.android.material.progressindicator.LinearProgressIndicator.<init>`
                    //     (or `CircularProgressIndicator.<init>`, `BaseProgressIndicator.<init>`,
                    //     or `Constructor.newInstance`/`newInstance0`, or `LayoutInflater.createView`/
                    //     `createViewFromTag`/`rInflate`/`inflate`), under `LayoutInflater.inflate` ->
                    //     adapter `onCreateViewHolder` -> `RecyclerView.LayoutManager` / `GridLayoutManager` /
                    //     `LinearLayoutManager` (`c1`, `P0`, `h0`, `layoutChunk`, `fill`, `onLayoutChildren`)
                    //     under `RecyclerView.onMeasure` (or `dispatchLayout`, `onLayout`), reached from a
                    //     framework layout/measure traversal pass (`ViewRootImpl.performMeasure` /
                    //     `performTraversals` / `doTraversal` or `Choreographer.doFrame` / `doCallbacks`),
                    //     thread state RUNNABLE (reported from a Droidlogic r34ay Android TV, SDK 28,
                    //     app 2.0.9-GOOGLE). Material Components' ProgressIndicator constructor performs
                    //     dynamic theme attribute resolution, drawable delegate allocations, and
                    //     animator setup in bytecode; it takes microseconds/milliseconds with no loops,
                    //     locks, file/network I/O, database access, or IPC, and cannot by itself occupy
                    //     the main thread for 5 seconds. The >5 s block was cold-start CPU starvation
                    //     on a budget TV SoC (Droidlogic r34ay) where multiple background workers
                    //     were concurrently RUNNABLE (BouncyCastle crypto / SSHD setup on worker-1,
                    //     keystore / Tink startup I/O on ufm-startup-io, DLNA HTTP fetch on DlnaFetchThread,
                    //     SSDP discovery on DlnaSsdpListener, NanoHttpd socket listener, and Firebase
                    //     measurement worker), saturating all CPU cores and starving the main looper
                    //     during normal framework layout measurement. The stack has zero application
                    //     business logic frames (`za.kilowatch.ultimatefilemanager`) and zero framework
                    //     blocking primitives anywhere on the stack (no `BinderProxy.transact`/
                    //     `transactNative`, `Object.wait`, `LockSupport.park`, `java.io.*`, `libcore.io.*`,
                    //     `java.net.*`, or `android.database.*`). The `AnrWatchdogThread` filter 79
                    //     (`isProgressIndicatorInflateStall`) now treats a main-thread stack whose top frame
                    //     is inside ProgressIndicator construction or reflection under LayoutInflater and
                    //     RecyclerView layout/measure passes, with no app business logic and no framework
                    //     blocking primitives, as a false positive and resets its heartbeat instead of
                    //     writing a spurious freeze report. Genuine freezes keeping the main thread parked
                    //     inside a blocking primitive (lock, file/network/database I/O, or binder call)
                    //     or app business logic continue to be reported.
                    val isProgressIndicatorInflateStall =
                        isProgressIndicatorInflateStall(topFrame, mainStackTrace)

                    // 80. The main thread is sampled inside a synchronous binder call to the
                    //     Android system server's ActivityTaskManager, ActivityClientController, or
                    //     ActivityManager while finishing an Activity — top frame
                    //     `android.os.BinderProxy.transactNative` / `transact`, under
                    //     `android.app.IActivityTaskManager$Stub$Proxy.finishActivity` (or
                    //     `IActivityClientController$Stub$Proxy.finishActivity`, `ActivityClient.finishActivity`,
                    //     `IActivityManager$Stub$Proxy.finishActivity`, `ActivityManagerProxy.finishActivity`),
                    //     reached from `android.app.Activity.finish` (or `finishAffinity`, `finishAfterTransition`,
                    //     `finishAndRemoveTask`) under back navigation, key dispatch, or user interaction,
                    //     thread state RUNNABLE (reported from an SDMC Q7 Android TV, SDK 30, app 2.0.6-GOOGLE).
                    //     When closing an Activity, framework `Activity.finish()` issues a synchronous two-way
                    //     Binder IPC (`finishActivity`) to `system_server`. Under system-server load or concurrent
                    //     background I/O on CPU-constrained Android TV hardware, the synchronous Binder IPC
                    //     round-trip can exceed 5 seconds while zero application code is executing. Because R8
                    //     minifies AndroidX back callbacks and ComponentActivity to short names lacking platform
                    //     package prefixes, `isPureFrameworkStack` evaluates to false. The `AnrWatchdogThread`
                    //     filter 80 (`isActivityFinishBinderStall`) now treats a main-thread stack whose top frame
                    //     is inside `BinderProxy.transact` / `transactNative` under `finishActivity`, with no app
                    //     business logic execution and no framework blocking primitives, as a false positive,
                    //     resetting its heartbeat instead of writing a spurious freeze report. Genuine freezes
                    //     keeping the main thread parked inside application business logic or blocking primitives
                    //     continue to be reported.
                    val isActivityFinishBinderStall =
                        isActivityFinishBinderStall(topFrame, mainStackTrace)

                    // 81. The main thread is sampled inside Material Components ShapeAppearance / ShapeableImageView
                    //     shape path calculation or mask updating during window layout traversal — top frame
                    //     `com.google.android.material.shape.ShapePath.addArc` (or other ShapePath operations),
                    //     `CornerTreatment.getCornerPath` / `RoundedCornerTreatment.getCornerPath`,
                    //     `ShapeAppearancePathProvider.calculatePath` / `setCornerPathAndTransform`, or
                    //     `ShapeableImageView.updateShapeMask` / `onSizeChanged` / `setFrame` / `layout`, under
                    //     `View.layout` / `setFrame` / `sizeChange` -> `ViewRootImpl.performLayout` /
                    //     `performTraversals` / `Choreographer.doFrame`, thread state RUNNABLE (reported from a
                    //     SCBC R3 Android TV, SDK 30, app 2.1.6-GOOGLE). Computing geometric corner arcs in ShapePath
                    //     is pure in-memory math taking nanoseconds with no loops, locks, file/network I/O, database
                    //     access, or IPC, and cannot by itself occupy the main looper for 5 s. The >5 s block was
                    //     cold-start CPU/storage contention on a budget TV SoC (SCBC R3) where multiple background
                    //     workers were concurrently active (BouncyCastle crypto / keystore setup on ufm-startup-io,
                    //     SharedPreferences queued-work syncing on queued-work-looper, Firebase installation file writes,
                    //     and network discovery threads), causing the watchdog to sample the main looper during normal
                    //     window layout traversal. Because R8 minifies ShapeAppearancePathProvider and CornerTreatment
                    //     to short names (e.g. `qu8`, `sc8`) that lack platform package prefixes, `isPureFrameworkStack`
                    //     evaluates to false. The `AnrWatchdogThread` filter 81 (`isShapeableImageViewLayoutStall`)
                    //     now treats a main-thread stack whose top frame is inside ShapeAppearance path calculation,
                    //     corner treatment, or ShapeableImageView sizing during layout traversals, with no app business
                    //     logic execution and no framework blocking primitives, as a false positive, resetting its
                    //     heartbeat instead of writing a spurious freeze report. Genuine freezes keeping the main
                    //     thread parked inside application business logic or blocking primitives continue to be reported.
                    val isShapeableImageViewLayoutStall =
                        isShapeableImageViewLayoutStall(topFrame, mainStackTrace)

                    // 82. The main thread is sampled inside Oppo / OnePlus / ColorOS OEM framework
                    //     reflection or trace hooks (`com.oplus.reflect.RefStaticMethod.call` /
                    //     `Method.invoke` / `Trace.traceBegin`) while scheduling display VSync — top frame
                    //     `java.lang.reflect.Method.invoke`, `com.oplus.reflect.RefStaticMethod.call`,
                    //     `android.os.Trace.traceBegin`, or `Choreographer.scheduleVsyncLocked` / `doScheduleVsync`,
                    //     reached from `Choreographer$FrameHandler.handleMessage` -> `Looper.loopOnce`, thread
                    //     state RUNNABLE (reported from a OnePlus AC2001, SDK 31, app 2.0.5-FOSS). In ColorOS
                    //     / OxygenOS ROMs, the vendor hooks framework `Trace.traceBegin` and Choreographer
                    //     using proprietary reflection helpers (`com.oplus.reflect.*`). Display VSync scheduling
                    //     takes microseconds with zero locks, disk/network I/O, database access, or IPC. The
                    //     >5 s block was device-side CPU contention or sleep/wake latency where the watchdog
                    //     heartbeat was delayed and caught the thread immediately upon awakening at the first
                    //     VSync scheduling pulse. Because `com.oplus.*` vendor classes injected by the ROM lack
                    //     standard platform prefixes, `isPureFrameworkStack` evaluates to false. The
                    //     `AnrWatchdogThread` filter 82 (`isOplusChoreographerVsyncTraceStall`) now treats a
                    //     main-thread stack inside Oppo / ColorOS reflection or trace hooks during Choreographer
                    //     VSync scheduling, with zero app business logic and no framework blocking primitives,
                    //     as a false positive, resetting its heartbeat instead of writing a spurious freeze report.
                    //     Genuine freezes keeping the main thread parked inside application business logic or
                    //     blocking primitives continue to be reported.
                    val isOplusChoreographerVsyncTraceStall =
                        isOplusChoreographerVsyncTraceStall(topFrame, mainStackTrace)

                    // 83. The main thread is sampled inside CrashReportManager's ActivityThread
                    //     transaction crash hook (`ensureLaunchingActivityRecord` or the
                    //     `ActivityThread.mH` Callback `handleMessage`) while the framework
                    //     dispatches an ActivityThread lifecycle transaction — e.g. top frame
                    //     `CrashReportManager.ensureLaunchingActivityRecord` (or R8-obfuscated
                    //     `ew1.d`), `Method.invoke`, or `Class.getMethods`, under
                    //     `CrashReportManager.installActivityThreadCrashHook$lambda` (or
                    //     `cw1.handleMessage`), sitting directly on `Handler.dispatchMessage`
                    //     -> `Looper.loopOnce` / `Looper.loop` -> `ActivityThread.main`, thread
                    //     state RUNNABLE (reported from a Google Google TV Streamer, SDK 34,
                    //     app 2.1.6-GOOGLE). The hook was installed on `ActivityThread.mH` to
                    //     pre-populate missing `ActivityClientRecord` entries and suppress
                    //     framework `profilerInfo` null crashes on Android 9+ TV and OEM ROMs.
                    //     When `mH` receives message 159 (`EXECUTE_TRANSACTION`), the hook executes
                    //     a microsecond-scale in-memory check before delegating to `mH.handleMessage`.
                    //     The >5 s block was startup CPU contention where background workers
                    //     (`ufm-startup-io`, Room DB initialization on `arch_disk_io_0`, and
                    //     Firebase `ScionFrontendApi`) delayed the looper or the watchdog heartbeat,
                    //     causing the watchdog to sample the main looper during normal activity
                    //     transaction dispatch. Because `CrashReportManager` frames belong to the
                    //     app package (or are minified to short names), `isPureFrameworkStack`
                    //     evaluates to false. The `AnrWatchdogThread` filter 83
                    //     (`isActivityThreadTransactionHookStall`) now treats a main-thread stack
                    //     inside the ActivityThread transaction crash hook sitting directly on
                    //     `Handler.dispatchMessage` -> `Looper.loopOnce` -> `ActivityThread.main`,
                    //     with zero application business logic and no framework blocking primitives,
                    //     as a false positive, resetting its heartbeat instead of writing a spurious
                    //     freeze report. Genuine freezes keeping the main thread parked inside
                    //     application business logic or blocking primitives continue to be reported.
                    val isActivityThreadTransactionHookStall =
                        isActivityThreadTransactionHookStall(topFrame, mainStackTrace)

                    // 84. The main thread is sampled during Activity stop lifecycle dispatch
                    //     (`ActivityThread.handleStopActivity` / `performStopActivityInner` ->
                    //     `Activity.dispatchActivityPreStopped` ->
                    //     `ReportFragment$LifecycleCallbacks.onActivityPreStopped` ->
                    //     `LifecycleRegistry` -> `OnBackPressedDispatcher` or lifecycle observers),
                    //     thread state RUNNABLE (reported from a Google Pixel 8, SDK 37,
                    //     app 2.2.4-FOSS). The sampled work is bounded in-memory lifecycle state
                    //     transitioning and OnBackPressedCallback cancellation executed by AndroidX
                    //     when an Activity is stopped. Because AndroidX classes (`LifecycleRegistry`,
                    //     `OnBackPressedDispatcher`) and CrashReportManager's ActivityThread.mH hook
                    //     are obfuscated by R8 to short non-platform names (`w65`, `v65`, `u65`, `vx3`,
                    //     `wx3`, `i41`), `isPureFrameworkStack` evaluates to false.
                    //     Background CPU contention or sleep/wake latency delayed the watchdog heartbeat
                    //     and caught the main thread during this microsecond-scale pointer and list
                    //     manipulation. The `AnrWatchdogThread` filter 84
                    //     (`isActivityStopLifecycleDispatchStall`) now treats a main-thread stack
                    //     inside the Activity stop lifecycle dispatch, with zero application business
                    //     logic and no framework blocking primitives, as a false positive and resets
                    //     its heartbeat instead of writing a spurious freeze report. Genuine freezes
                    //     keeping the main thread parked inside application business logic or blocking
                    //     primitives continue to be reported.
                    val isActivityStopLifecycleDispatchStall =
                        isActivityStopLifecycleDispatchStall(topFrame, mainStackTrace)

                    // 85. The main thread is sampled during layout inflation while initializing
                    //     a MaterialButton or updating its text/icon state
                    //     (`MaterialButton.onTextChanged`, `MaterialButton.u`, `TextView.setText`,
                    //     `TextView.<init>`, `Button.<init>`, `MaterialButton.<init>`),
                    //     thread state RUNNABLE (reported from a Hivendor TVBOX, SDK 28, app 2.2.1-GOOGLE).
                    //     During layout inflation under Activity `onCreate` (or window setup),
                    //     `MaterialButton` initializes its text and icon bounds via `TextView.setText`
                    //     and `onTextChanged`. On low-end CPU-constrained Android TV devices, concurrent
                    //     background worker threads (Firebase, SSDP/DLNA discovery, HTTP server listeners)
                    //     cause CPU contention that momentarily stretches layout inflation duration
                    //     beyond the watchdog threshold while the main thread is simply executing
                    //     in-memory MaterialButton layout math. Because `MaterialButton` and R8-minified
                    //     view inflation frames are non-platform classes, `isPureFrameworkStack`
                    //     evaluates to false, and filter 11 (`isMaterialButtonInflateStall`) only checked
                    //     for `TextView.setCompoundDrawablePadding`. Filter 85
                    //     (`isMaterialButtonLayoutInflateStall`) detects when the main thread is executing
                    //     MaterialButton layout/text initialization during layout inflation under an
                    //     Activity lifecycle callback with zero application business logic and no
                    //     framework blocking primitives held.
                    val isMaterialButtonLayoutInflateStall =
                        isMaterialButtonLayoutInflateStall(topFrame, mainStackTrace)

                    // 86. The main thread is sampled inside Android Formatter or ICU number
                    //     formatting (`android.text.format.Formatter.formatFileSize` /
                    //     `formatShortFileSize` / `formatRoundedBytesResult` / `formatMeasureShort`,
                    //     `java.text.Format.format`, `android.icu.text.MeasureFormat.format`,
                    //     `android.icu.number.LocalizedNumberFormatter.formatImpl`,
                    //     `NumberFormatterImpl.formatStatic`, `MutablePatternModifier.processQuantity`,
                    //     `LongNameHandler.processQuantity`, `RoundingUtils.getPluralSafe`,
                    //     `DecimalQuantity_AbstractBCD.getStandardPlural`, `PluralRules.select` /
                    //     `PluralRules$RuleList.selectRule`), thread state RUNNABLE (reported from a
                    //     Google Google TV Streamer, SDK 34, app 2.2.1-GOOGLE). Formatting a file size or byte
                    //     count into a human-readable display string is pure in-memory string formatting
                    //     taking microseconds with zero locks, disk/network I/O, database access, or IPC.
                    //     Under CPU contention from concurrent background workers (thumbnail generation via
                    //     `MediaMetadataRetriever` on `DefaultDispatcher`, network streaming, and Room DB
                    //     disk I/O on `arch_disk_io_*` threads on Android TV streamer devices), the looper
                    //     or watchdog heartbeat is delayed, causing the watchdog to sample the main thread
                    //     during this brief formatting calculation. Because R8 minifies caller callbacks
                    //     and lambda wrappers to short names (`kd3.b`, `dz9.invoke`, `cd.run`) that lack
                    //     platform package prefixes, `isPureFrameworkStack` evaluates to false. Filter 86
                    //     (`isFormatterFileSizeStall`) detects when the main thread is executing in-memory
                    //     `Formatter.formatFileSize` or ICU number formatting under standard Looper / Handler
                    //     dispatch with zero application business logic and no framework blocking primitives held.
                    val isFormatterFileSizeStall =
                        isFormatterFileSizeStall(topFrame, mainStackTrace)

                    // 87. The main thread is sampled during layout inflation while initializing
                    //     a TextInputLayout or its internal delegates (EndCompoundLayout, StartCompoundLayout,
                    //     IndicatorViewController, CollapsingTextHelper, MaterialShapeDrawable, etc.),
                    //     thread state RUNNABLE (reported from an SDMC G1 Android TV box, SDK 34, app 2.2.1-GOOGLE).
                    //     During layout inflation under Activity onCreate or window view creation,
                    //     TextInputLayout resolves styled attributes, builds shape appearance models,
                    //     and initializes its subcomponent delegates. On CPU-constrained Android TV devices,
                    //     concurrent background worker threads (Firebase, SSDP/DLNA discovery, HTTP server listeners)
                    //     cause CPU contention that momentarily stretches layout inflation duration
                    //     beyond the watchdog threshold while the main thread is simply executing
                    //     in-memory layout initialization. Because TextInputLayout's internal helper classes
                    //     are minified by R8 to short names (e.g. bz1, as, dg1) lacking platform package prefixes,
                    //     isPureFrameworkStack evaluates to false, and Filter 10 (isColdStartLayoutInflateStall)
                    //     requires topFrame.methodName == "<init>". Filter 87 (isTextInputLayoutInflateStall)
                    //     detects when the main thread is executing in-memory TextInputLayout construction
                    //     during layout inflation under an Activity lifecycle or window creation callback,
                    //     with zero application business logic and no framework blocking primitives held.
                    val isTextInputLayoutInflateStall =
                        isTextInputLayoutInflateStall(topFrame, mainStackTrace)

                    // 88. The main thread is sampled inside a HONOR / Huawei vendor
                    //     framework factory or trace method (`hihonor.android.common.HwFrameworkFactoryImpl.getHiTraceHandler`,
                    //     `huawei.android.common.HwFrameworkFactoryImpl.getHiTraceHandler`,
                    //     `android.common.HwFrameworkFactory.getHiTraceHandler`, or HiTrace trace handlers)
                    //     while the main looper executes or loops (`Looper.loopOnce`, `Looper.loop`, or
                    //     `Handler.dispatchMessage`), thread state RUNNABLE (reported from a HONOR CRT-LX3,
                    //     SDK 31, app 2.2.1-GOOGLE). In Magic UI / EMUI ROMs, the vendor instruments
                    //     `android.os.Looper.loopOnce` to invoke `HwFrameworkFactory.getHiTraceHandler()`
                    //     on each looper iteration. Obtaining the vendor trace handler takes nanoseconds
                    //     with zero locks, disk/network I/O, database access, or IPC. The >5 s block was
                    //     device-side CPU contention where background workers (Room indexing on
                    //     `DefaultDispatcher`, `MediaStoreObserverThread`, and multiple `arch_disk_io_*` threads)
                    //     delayed the watchdog heartbeat and sampled the main thread while looping in the
                    //     main looper. Because `hihonor.*` vendor classes injected by the ROM lack standard
                    //     platform prefixes, `isPureFrameworkStack` evaluated to false. The
                    //     `AnrWatchdogThread` filter 88 (`isHonorHuaweiHiTraceLooperStall`) now treats a
                    //     main-thread stack inside HONOR / Huawei trace handler or factory lookup during
                    //     Looper execution, with zero app business logic and no framework blocking primitives,
                    //     as a false positive, resetting its heartbeat instead of writing a spurious freeze report.
                    //     Genuine freezes keeping the main thread parked inside application business logic or
                    //     blocking primitives continue to be reported.
                    val isHonorHuaweiHiTraceLooperStall =
                        isHonorHuaweiHiTraceLooperStall(topFrame, mainStackTrace)

                    // 89. The main thread is sampled during Activity destruction, window removal,
                    //     or view hierarchy detachment (`ActivityThread.handleDestroyActivity` /
                    //     `performDestroyActivity` -> `DestroyActivityItem.execute` ->
                    //     `WindowManagerGlobal.removeViewImmediate` / `removeViewLocked` ->
                    //     `ViewRootImpl.die` / `doDie` -> `ViewRootImpl.dispatchDetachedFromWindow` ->
                    //     `ViewGroup.dispatchDetachedFromWindow` -> `View.cleanupDraw` /
                    //     `onDetachedFromWindowInternal` / `cancelInvalidate` ->
                    //     `Handler.removeMessages` / `MessageQueue.removeMessagesLegacy`),
                    //     thread state RUNNABLE (reported from a Samsung SM-A346E, Android 16 / SDK 36,
                    //     app 2.2.6-GOOGLE). During Activity teardown or window dismissal, the Android
                    //     framework dispatches window removal and view detachment recursively through
                    //     the view tree, cleaning up draw state and canceling pending invalidation
                    //     messages in the Handler/MessageQueue. This is pure in-memory framework view
                    //     teardown taking microseconds with no loops, locks, file/network I/O, database
                    //     access, or IPC. Because `CrashReportManager`'s `ActivityThread.mH` hook callback
                    //     (`installActivityThreadCrashHook`) sits on `ActivityThread$H.handleMessage`,
                    //     the stack trace contains `za.kilowatch.ultimatefilemanager` frames, causing
                    //     `isPureFrameworkStack` to evaluate to false. Background CPU contention delayed
                    //     the watchdog heartbeat and caught the main thread during this brief in-memory
                    //     view detachment pass. The `AnrWatchdogThread` filter 89
                    //     (`isActivityDestroyViewDetachStall`) now treats a main-thread stack inside
                    //     Activity destruction or window view hierarchy detachment, with zero application
                    //     business logic and no framework blocking primitives held, as a false positive,
                    //     resetting its heartbeat instead of writing a spurious freeze report. Genuine
                    //     freezes keeping the main thread parked inside application business logic or
                    //     blocking primitives continue to be reported.
                    val isActivityDestroyViewDetachStall =
                        isActivityDestroyViewDetachStall(topFrame, mainStackTrace)

                    // 90. The main thread is sampled inside Android framework `QueuedWork.waitToFinish()`
                    //     or `QueuedWork.processPendingWork()` during Activity or Service lifecycle teardown
                    //     (`ActivityThread.handleStopActivity` / `performStopActivityInner` / `handlePauseActivity`
                    //     -> `QueuedWork.waitToFinish` -> `QueuedWork.processPendingWork`), thread state
                    //     BLOCKED or RUNNABLE (reported from a Hisense SmartTV 4K, Android 11 / SDK 31,
                    //     app 2.2.4-GOOGLE). During Activity stop or lifecycle boundaries, framework
                    //     `ActivityThread.handleStopActivity` unconditionally invokes `QueuedWork.waitToFinish()`
                    //     on the main thread to flush pending asynchronous `SharedPreferences` writes to disk.
                    //     On flash-constrained TV hardware under concurrent background disk I/O, background
                    //     disk writes executed by `queued-work-looper` hold `sProcessingWork`, causing the main
                    //     thread to wait on `synchronized (sProcessingWork)` at `QueuedWork.processPendingWork`
                    //     for >5 s. Because CrashReportManager's ActivityThread.mH hook (`installActivityThreadCrashHook`)
                    //     sits on `ActivityThread$H.handleMessage` and was obfuscated by R8 to a short name
                    //     (`ww1`), `isPureFrameworkStack` evaluated to false. The `AnrWatchdogThread` filter 90
                    //     (`isQueuedWorkWaitToFinishStall`) now treats a main-thread stack inside QueuedWork
                    //     lifecycle teardown, with zero application business logic and no framework blocking
                    //     primitives held, as a false positive, resetting its heartbeat instead of writing a
                    //     spurious freeze report. Genuine freezes keeping the main thread parked inside
                    //     application business logic or blocking primitives continue to be reported.
                    val isQueuedWorkWaitToFinishStall =
                        isQueuedWorkWaitToFinishStall(topFrame, mainStackTrace)

                    // 91. The main thread is sampled inside an Activity constructor or its
                    //     AndroidX/framework super-constructor initialization chain during
                    //     reflection-based activity instantiation (e.g. `ActivityThread.performLaunchActivity`
                    //     -> `Instrumentation.newActivity` -> `AppComponentFactory.instantiateActivity`
                    //     -> `Class.newInstance` -> `SafPickerActivity.<init>` -> `AppCompatActivity.<init>`
                    //     -> `FragmentActivity.<init>` -> `ComponentActivity.<init>`), thread state RUNNABLE
                    //     (reported on skyworth SWTV-22AE, Android 11 / SDK 30, app 2.2.4-GOOGLE).
                    //     During Activity launch, the Android framework instantiates the Activity class
                    //     via reflection (`Class.newInstance`). In Dalvik/ART bytecode, the Activity's `<init>`
                    //     constructor invokes `super.<init>()` up the hierarchy before any subclass
                    //     constructor body or field initializers execute. In AndroidX, `ComponentActivity.<init>`
                    //     initializes in-memory architecture components (SavedStateRegistry, LifecycleRegistry,
                    //     ContextAwareHelper, ActivityResultRegistry). On low-end Android TV hardware under heavy
                    //     background CPU contention, the watchdog timer can expire while the main thread is
                    //     executing this in-memory constructor chain. Because the stack contains the Activity's
                    //     `<init>` and R8-obfuscated AndroidX superclasses, `isPureFrameworkStack` evaluates to
                    //     false, and Filter 26 (`isActivityConstructorLifecycleStall`) only matched when
                    //     `topFrame?.methodName == "getLifecycle"`. The `AnrWatchdogThread` filter 91
                    //     (`isActivityConstructorInstantiationStall`) treats a main-thread stack inside
                    //     reflection Activity instantiation, with zero application business logic and no
                    //     framework blocking primitives held, as a false positive, resetting its heartbeat
                    //     instead of writing a spurious freeze report. Genuine freezes keeping the main thread
                    //     parked inside application business logic or blocking primitives continue to be reported.
                    val isActivityConstructorInstantiationStall =
                        isActivityConstructorInstantiationStall(topFrame, mainStackTrace)

                    // 92. The main thread is sampled inside Android framework `Activity.onDestroy()`
                    //     while unregistering `OnBackInvokedCallback` via `WindowOnBackInvokedDispatcher` /
                    //     `ProxyOnBackInvokedDispatcher` (e.g. `ActivityThread.handleDestroyActivity` /
                    //     `performDestroyActivity` -> `Instrumentation.callActivityOnDestroy` ->
                    //     `Activity.performDestroy` -> `Activity.onDestroy` ->
                    //     `ProxyOnBackInvokedDispatcher.unregisterOnBackInvokedCallback` ->
                    //     `WindowOnBackInvokedDispatcher.unregisterOnBackInvokedCallback` ->
                    //     `WindowOnBackInvokedDispatcher.removeCallbackInternal` -> `TreeMap.get` ->
                    //     `TreeMap.getEntry`), thread state RUNNABLE (reported on motorola moto g play - 2026,
                    //     Android SDK 36, app 2.1.5-FOSS).
                    //     In Android 13+ (API 33+) and modern Android 15/16 (SDK 35-36), Predictive Back
                    //     Navigation registers and unregisters back callbacks with `WindowOnBackInvokedDispatcher`.
                    //     When an Activity is destroyed, framework `Activity.onDestroy()` unregisters the
                    //     activity's default back invoked callback from an in-memory `TreeMap` / `PriorityQueue`
                    //     inside `WindowOnBackInvokedDispatcher`. This is pure in-memory framework callback
                    //     removal taking nanoseconds with no loops, locks, file/network I/O, database access,
                    //     or IPC. In release builds, the Activity class is obfuscated by R8 to short names
                    //     (e.g. `mm.onDestroy`, `mm.s`), and `CrashReportManager`'s `ActivityThread.mH` hook
                    //     callback sits on `ActivityThread$H.handleMessage` (obfuscated as `n31.handleMessage`),
                    //     causing `isPureFrameworkStack` to evaluate to false. Filter 89
                    //     (`isActivityDestroyViewDetachStall`) does not match because view hierarchy detachment
                    //     (`ViewRootImpl.die`) has already concluded or occurs separately from `Activity.onDestroy()`.
                    //     The `AnrWatchdogThread` filter 92 (`isActivityDestroyBackCallbackStall`) treats a
                    //     main-thread stack inside `Activity.onDestroy()` back callback unregistration, with
                    //     zero application business logic and no framework blocking primitives held, as a false
                    //     positive, resetting its heartbeat instead of writing a spurious freeze report. Genuine
                    //     freezes keeping the main thread parked inside application business logic or blocking
                    //     primitives continue to be reported.
                    val isActivityDestroyBackCallbackStall =
                        isActivityDestroyBackCallbackStall(topFrame, mainStackTrace)

                    // 93. The main thread is sampled inside Material Components MaterialCheckBox
                    //     construction (`MaterialCheckBox.a` / `MaterialCheckBox.<init>`) during
                    //     `LayoutInflater.inflate` under an Activity/Dialog lifecycle callback,
                    //     thread state RUNNABLE (reported on Google rk3326_sgo, Android SDK 32,
                    //     app 2.2.6-GOOGLE). Pure in-memory Material widget initialization under
                    //     background CPU/disk contention with zero app business logic and no
                    //     blocking primitives held.
                    val isMaterialCheckBoxLayoutInflateStall =
                        isMaterialCheckBoxLayoutInflateStall(topFrame, mainStackTrace)

                    // 94. The main thread is sampled inside `StaticLayout.generate` (or sibling
                    //     `StaticLayout` / `StaticLayout$Builder.build` frames) during a
                    //     `TextView.setText` -> `checkForRelayout` -> `makeNewLayout` ->
                    //     `makeSingleLayout` relayout dispatched by a main-looper Runnable
                    //     (`run()` sitting directly on `Handler.handleCallback`), thread state
                    //     RUNNABLE (reported on Haier Haier MatrixTV DE, Android 14 / SDK 34,
                    //     app 2.2.6-GOOGLE). Counterpart to Filter 65 (`LineBreaker$Result`
                    //     top frame) sampled one frame higher in `StaticLayout.generate`.
                    val isTextViewSetTextStaticLayoutStall =
                        isTextViewSetTextStaticLayoutStall(topFrame, mainStackTrace)

                    // 95. The main thread is sampled inside `Paint.nGetRunCharacterAdvance` /
                    //     `TextLine` / `BoringLayout.isBoring` during a `TextView.setText` ->
                    //     `checkForRelayout` -> `makeNewLayout` -> `makeSingleLayout` relayout
                    //     dispatched by a main-looper Runnable (`run()` sitting directly on
                    //     `Handler.handleCallback`), reported on Haier Haier MatrixTV DE,
                    //     Android 14 / SDK 34, app 2.2.6-GOOGLE. Single-line `BoringLayout`
                    //     counterpart to Filter 65 (`LineBreaker`) and Filter 94 (`StaticLayout`).
                    val isTextViewSetTextBoringLayoutStall =
                        isTextViewSetTextBoringLayoutStall(topFrame, mainStackTrace)

                    // 96. The main thread is sampled inside `ICU.initLocaleDataNative` /
                    //     `LocaleData.initLocaleData` / `NumberFormat.getPercentInstance` while
                    //     `ProgressBar.<init>` formats its accessibility state description during
                    //     Activity/Dialog layout inflation (`setContentView` -> `LayoutInflater`),
                    //     thread state RUNNABLE (reported on KONKA STREAM 2K Google TV, Android 11
                    //     / SDK 30, app 2.2.8-GOOGLE). One-time cold-start framework ICU locale
                    //     initialization under background CPU/flash contention with zero app
                    //     business logic and no blocking primitives held.
                    val isProgressBarIcuLocaleInitInflateStall =
                        isProgressBarIcuLocaleInitInflateStall(topFrame, mainStackTrace)

                    // 97. The main thread is sampled inside `AssetManager.nativeOpenXmlAsset` /
                    //     `openXmlBlockAsset` / `Resources.loadXmlResourceParser` while reading
                    //     a compiled layout XML (`LayoutInflater.inflate` -> `Resources.getLayout`)
                    //     inside a user click / D-pad press handler (`View.performClick` /
                    //     `onClick`) before `Dialog.show()` is invoked, thread state RUNNABLE
                    //     (reported on Sony BRAVIA 4K AE2, Android 14 / SDK 34, app 2.2.8-GOOGLE).
                    //     Pre-`Dialog.show()` counterpart to Filter 3 (`isDialogLayoutResourceStall`)
                    //     with zero app business logic and no blocking primitives held.
                    val isClickLayoutResourceLoadStall =
                        isClickLayoutResourceLoadStall(topFrame, mainStackTrace)

                    // 98. The main thread is sampled inside `AssetManager.nativeApplyStyle` /
                    //     `applyStyle` / `obtainStyledAttributes` while the framework constructs
                    //     `DecorView.<init>` under `PhoneWindow.installDecor` / `generateDecor` /
                    //     `getDecorView` during Activity cold-start `onCreate` (e.g.
                    //     `enableEdgeToEdge()` or `setContentView()`), thread state RUNNABLE
                    //     (reported on SkyworthDigital 4K Android TV Box, Android 14 / SDK 34,
                    //     app 2.2.6-GOOGLE). Counterpart to Filter 47
                    //     (`isActivityColdStartTransitionInflateStall`), with zero app business
                    //     logic and no blocking primitives held.
                    val isDecorViewInstallStyleStall =
                        isDecorViewInstallStyleStall(topFrame, mainStackTrace)

                    // 99. The main thread is sampled inside pure in-memory AndroidX / Material
                    //     dialog construction (`MaterialAlertDialogBuilder.create` ->
                    //     `AlertDialog$Builder.create` -> `AlertDialog.<init>` ->
                    //     `AppCompatDialog.<init>` -> `ComponentDialog.<init>` ->
                    //     `OnBackPressedDispatcher.<init>`, obfuscated in release builds)
                    //     triggered by a user click / D-pad press (`View.performClick` /
                    //     `onClick`), thread state RUNNABLE (reported on TCL Smart TV, Android 11
                    //     / SDK 30, app 2.2.6-GOOGLE). Counterpart to Filter 3 and Filter 97 with
                    //     zero app business logic and no blocking primitives held.
                    val isClickDialogCreateInitStall =
                        isClickDialogCreateInitStall(topFrame, mainStackTrace)

                    // 100. The main thread is sampled inside APK string-pool lookup
                    //      (`StringBlock.getSequence` / `ApkAssets.getStringFromPool` /
                    //      `AssetManager.getResourceText`) via `Context.getString` inside a
                    //      main-looper Runnable (`run()` sitting directly on
                    //      `Handler.handleCallback`), reported on Haier Haier MatrixTV DE,
                    //      Android 14 / SDK 34, app 2.2.6-GOOGLE. Counterpart to Filter 14
                    //      (`isVectorDrawableStringPoolStall`) with zero app business logic
                    //      and no blocking primitives held.
                    val isHandlerStringResourceLookupStall =
                        isHandlerStringResourceLookupStall(topFrame, mainStackTrace)

                    if (isHandlerStringResourceLookupStall || isClickDialogCreateInitStall || isDecorViewInstallStyleStall || isClickLayoutResourceLoadStall || isProgressBarIcuLocaleInitInflateStall || isTextViewSetTextBoringLayoutStall || isTextViewSetTextStaticLayoutStall || isMaterialCheckBoxLayoutInflateStall || isActivityDestroyBackCallbackStall || isActivityConstructorInstantiationStall || isQueuedWorkWaitToFinishStall || isActivityDestroyViewDetachStall || isHonorHuaweiHiTraceLooperStall || isTextInputLayoutInflateStall || isFormatterFileSizeStall || isMaterialButtonLayoutInflateStall || isActivityStopLifecycleDispatchStall || isActivityThreadTransactionHookStall || isOplusChoreographerVsyncTraceStall || isShapeableImageViewLayoutStall || isActivityFinishBinderStall || isProgressIndicatorInflateStall || isActivityTaskDescriptionBinderStall || isConstraintLayoutTextMeasureStall || isRecyclerViewCheckBoxInflateEnqueueMessageStall || isRecyclerViewLayoutDecoratedStall || isAlertDialogLayoutTextMeasureStall || isConstraintLayoutMeasureLinearSystemStall || isResourceTypeNameLayoutInflateStall || isSnackbarInflateColorStateListStall || isSystemJobServiceCreateStall || isViewSaveAttributeStyleableInflateStall || isAccessibilityConnectionBinderStall || isCaseMapAllCapsButtonInflateStall || isActivityOnCreateCollectionIteratorStall || isTextViewSetTextLineBreakerStall || isActivityColdStartOverScrollerStall || isMediaTekBoostFwkScenarioStall || isLibraryPriorityBlockingQueueEnqueueStall || isTrimMemoryDispatchStall || isVectorDrawableNativeAllocationDrawStall || isIdleInLooper || isPureFrameworkStack || isDialogLayoutResourceStall || tickerJustRan || isServiceClassInitStall || isAnimationReflectionStall || isRecyclerViewFocusSearchStall || isServiceConnectionBinderStall || isActivityOnStartLifecycleStall || isTrivialStringBuilderStartStall || isMaterialButtonInflateStall || isAutofillSyncResultStall || isRecyclerViewFocusSearchInflateStall || isVectorDrawableStringPoolStall || isFileProviderUriEncodeStall || isSpannableSpanRemovalStall || isTextDrawFrameStall || isTextMeasurementDuringInputStall || isSystemJobServiceStartStall || isBareRunTopPostStallStall || isVendorSdkServiceLookupStall || isDeepEqualsChainStall || isActivityLaunchBinderStall || isActivityOnCreateViewLookupStall || isTextMeasureSpanQueryStall || isActivityConstructorLifecycleStall || isLibraryThreadConstructionStall || isVendorFrameSkipLoggingStall || isActivityResumedLifecycleDispatchStall || isActivityPostResumeLifecycleDispatchStall || isPostDelayedFromFreshRunStall || isVendorLooperObserverPostStall || isRecyclerViewTextLayoutStall || isColdStartLayoutInflateStall || isSystemServiceFetchBinderStall || isThreadPoolWorkerCreateStall || isFreshRunBodyEntryStall || isRecyclerViewObfuscatedBindLayoutStall || isRecyclerViewBindResourceLookupStall || isActivityOnResumeStringBuildStall || isRecyclerViewCheckBoxInflateStall || isViewPropertyAnimatorChainingStall || isActivityOnCreateLibraryInitStall || isNativeAllocationRegistryTextLayoutStall || isVendorFrameSkipTrancareBinderStall || isActivityColdStartFactoryInflateStall || isVendorRtgSchedClassInitStall || isActivityColdStartTransitionInflateStall || isTextViewFocusSetTextColorStall || isNativeAllocationRegistryButtonInflateStall || isLibraryHandlerBinderStall || isHandlerInflateXmlDrawableStall || isInsetsDispatchClassInitStall || isTextMeasureWrapContentStall || isLinkedBlockingQueueFreshRunInitStall || isSaveInstanceStateUnparcelStall || isTextMeasureBoringLayoutStall || isMediaSessionSyncBinderStall || isRecyclerViewBindSetImageResourceStall) {
                        // Reset lastTickTimestamp so false positive is cleared
                        lastTickTimestamp = SystemClock.uptimeMillis()
                    } else if (!reportWrittenThisSession) {
                        val sb = StringBuilder()
                        sb.appendLine("Thread: main [state=${mainThread.state}]")
                        mainStackTrace.forEach { sb.appendLine("  at $it") }
                        sb.appendLine()

                        Thread.getAllStackTraces().filterKeys { it.name != "main" }.forEach { (t, frames) ->
                            sb.appendLine("Thread: ${t.name} [state=${t.state}]")
                            frames.forEach { sb.appendLine("  at $it") }
                            sb.appendLine()
                        }
                        writeAnrReport(app, sb.toString())
                        reportWrittenThisSession = true
                        Log.w(TAG, "ANR detected — main thread frozen for ${blockedDuration}ms — report written")
                    }
                } else {
                    // Main thread is responsive, reset session flag if previously set
                    if (blockedDuration < 2_000L) {
                        reportWrittenThisSession = false
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Error in watchdog check", t)
            }
        }
            mainHandler.removeCallbacks(ticker)
        }
    }
}
