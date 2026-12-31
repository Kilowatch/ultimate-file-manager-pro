# Implementation Plan: Suppress Unactionable Android System-Server Death (`DeadSystemException`) Crash Reports

## Goals

Eliminate unactionable crash reports and next-launch crash prompts caused by Android `system_server` death (`android.os.DeadSystemException` and `android.os.DeadSystemRuntimeException`), including the main-thread activity-launch crash reported in `error.txt`, while preserving clean process termination and full reporting for all genuine app crashes:

- **FR-01 / NFR-01 / NFR-03:** Detect direct and arbitrarily nested `DeadSystemException` / `DeadSystemRuntimeException` throwables across all threads and all supported Android API levels (API 26–37, including below API 33 where `DeadSystemRuntimeException` does not exist) using class-name hierarchy matching with bounded, cycle-safe cause traversal.
- **FR-02 / FR-03 / FR-06:** In `CrashReportManager.install(...)`, skip writing a crash report, emit a concise `Log.w` diagnostic, and immediately delegate to `defaultHandler?.uncaughtException(thread, throwable)` so the dying process terminates cleanly (without attempting to loop `Looper.loop()`).
- **FR-04:** In `CrashReportDialogHelper.maybeShowCrashReportDialog(...)`, silently delete any pre-existing pending crash reports on disk whose parsed fields indicate a `DeadSystemException` or `DeadSystemRuntimeException` crash, looping safely so a genuine pending report behind a stale `DeadSystem` report is still shown.
- **FR-05:** Ensure unrelated `DeadObjectException`, generic `RemoteException`, and all genuine application crashes continue to be recorded and prompted without regression.
- **NFR-05:** Verify all positive, negative, nested, cyclic, pre-API-33, API-33+, and stale-report-cleanup cases with automated unit tests.

---

## Architecture Overview

Because `CrashReportManager.kt` is already 8,677 lines long and mixes Android framework calls (`android.util.Log`, `Handler`, reflection) with classification logic, we isolate the system-server death detection logic into a dedicated, pure-Kotlin helper object: **`DeadSystemCrashClassifier`** (`za.kilowatch.ultimatefilemanager.support`).

### Key Design Decisions

1. **Class-Name Hierarchy Matching (Zero Compile-Time API-33 Dependency):**
   - `DeadSystemRuntimeException` was introduced in Android 13 (API 33). Checking `throwable is DeadSystemRuntimeException` directly could risk verification/class-loading issues on older ART runtimes (API 26–32).
   - Instead, `DeadSystemCrashClassifier.isDeadSystemCrash(throwable)` walks each `Throwable` in the cause chain and inspects its class hierarchy (`clazz` → `clazz.superclass` → …) against exact fully qualified class names:
     - `"android.os.DeadSystemException"`
     - `"android.os.DeadSystemRuntimeException"`
   - Because `DeadSystemException` is a subclass of `DeadObjectException` (and NOT vice versa), walking upward from a plain `android.os.DeadObjectException` visits `DeadObjectException` → `RemoteException` → `AndroidException` → `Exception` → `Throwable` → `Object` and **never** matches `"android.os.DeadSystemException"`. At the same time, any OEM subclass of `DeadSystemException` or `DeadSystemRuntimeException` **does** match.

2. **Bounded, Cycle-Safe Cause Traversal:**
   - Guard cause-chain traversal with both an identity-based visited set (`Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())`) and a hard depth cap (`MAX_CAUSE_DEPTH = 32`) so malformed or cyclic `Throwable.cause` graphs cannot hang or overflow the stack.

3. **Pure Kotlin (Zero `android.util.Log`):**
   - `DeadSystemCrashClassifier` uses only JDK/Kotlin standard library types (`IdentityHashMap`, `Collections`, `Throwable`, `Map<String, String>`), keeping it cleanly testable under both plain JUnit and Robolectric without `isReturnDefaultValues = true`.

4. **Clean Termination vs. Looper Resumption:**
   - Unlike the existing `isLaunchActivityProfilerInfoCrash`, `isActivityLifecycleCallbackCrash`, and `isActivityStoppedTransactionTooLargeCrash` guards (which swallow the exception and resume `Looper.loop()`), a `DeadSystemException` means Android's `system_server` is dead and the OS is restarting/tearing down all app processes.
   - Therefore, `installActivityThreadCrashHook()` intentionally does **not** swallow `DeadSystemRuntimeException` — it rethrows to the uncaught exception handler, where `CrashReportManager.install(...)` intercepts it before `writeCrashReport(...)`, logs a warning, and delegates directly to `defaultHandler?.uncaughtException(thread, throwable)`.

5. **Safe Multi-File Drain in `CrashReportDialogHelper`:**
   - When `maybeShowCrashReportDialog(...)` runs on `Dispatchers.IO`, it currently inspects only the first pending JSON file returned by `getPendingReportFile(app)`.
   - We update it to loop (guarded by a `seenPaths: MutableSet<String>` to prevent infinite loops if a file cannot be deleted) while pending files exist:
     - If `DeadSystemCrashClassifier.isDeadSystemReportFields(fields)` is true → delete the file (`CrashReportManager.deleteReport(reportFile)`) and continue checking the next pending file.
     - If `reportType == "anr"` and already reported → delete and continue.
     - Otherwise → break and display the dialog on `Dispatchers.Main` for that valid report.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/support/DeadSystemCrashClassifier.kt` — Pure-Kotlin `DeadSystem` crash & report classifier
- **What:** Provides stateless, API-safe, cycle-safe classification of `DeadSystemException` / `DeadSystemRuntimeException` throwables and serialized pending crash report fields.
- **Key details:**
  - `object DeadSystemCrashClassifier`
  - Constants:
    - `private const val DEAD_SYSTEM_EXCEPTION = "android.os.DeadSystemException"`
    - `private const val DEAD_SYSTEM_RUNTIME_EXCEPTION = "android.os.DeadSystemRuntimeException"`
    - `private const val MAX_CAUSE_DEPTH = 32`
  - `fun isDeadSystemCrash(throwable: Throwable?): Boolean`
    - Returns `false` if `throwable == null`.
    - Walks `current = current.cause` up to `MAX_CAUSE_DEPTH` steps, tracking visited instances with `Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())`.
    - For each `Throwable`, walks `clazz = current.javaClass` → `clazz.superclass` until `null` and returns `true` if `clazz.name == DEAD_SYSTEM_EXCEPTION || clazz.name == DEAD_SYSTEM_RUNTIME_EXCEPTION`.
  - `fun isDeadSystemReportFields(fields: Map<String, String>): Boolean`
    - Checks `(fields["type"]?.ifBlank { "crash" } ?: "crash") == "crash"`; returns `false` for `"anr"` or empty map.
    - Inspects `exception_class`, `message`, and `stack_trace`:
      - Returns `true` if `exceptionClass` equals `DEAD_SYSTEM_EXCEPTION` or `DEAD_SYSTEM_RUNTIME_EXCEPTION`.
      - Returns `true` if `message` or `stackTrace` contains `DEAD_SYSTEM_EXCEPTION` or `DEAD_SYSTEM_RUNTIME_EXCEPTION`.
    - Returns `false` otherwise (e.g., plain `DeadObjectException`, `RemoteException`, `NullPointerException`).

### `app/src/test/java/za/kilowatch/ultimatefilemanager/support/DeadSystemCrashClassifierTest.kt` — Unit tests for `DeadSystemCrashClassifier` & `CrashReportManager` integration
- **What:** Automated Robolectric + JUnit 4 test suite verifying every functional requirement, non-functional requirement, and edge case across both Android 13 (SDK 33) and pre-Android 13 (SDK 28).
- **Key details:**
  - `@RunWith(RobolectricTestRunner::class)` with per-test `@Config(sdk = [33])` and `@Config(sdk = [28])`.
  - Positive tests:
    - Direct `DeadSystemRuntimeException` (SDK 33) — matches `error.txt`.
    - Direct `DeadSystemException` (SDK 28 & SDK 33).
    - `RuntimeException(DeadSystemException())` (pre-API-33 `rethrowFromSystemServer()` pattern).
    - Multi-level nested cause (`IllegalStateException(RuntimeException(DeadSystemException()))`).
    - Subclass of `DeadSystemException` / `DeadSystemRuntimeException`.
  - Negative tests:
    - `null` throwable.
    - Plain `android.os.DeadObjectException` (parent class — must NOT match).
    - Plain `android.os.RemoteException`, `NullPointerException`, `IllegalStateException`, `RuntimeException("DeadSystemException")` (message-only without actual `DeadSystem` throwable in cause chain — must NOT match `isDeadSystemCrash`).
  - Safety tests:
    - Cyclic cause chain (using `initCause` / custom `Throwable` override returning self or 2-node cycle) terminates cleanly and returns `false` (or `true` if cycle contains `DeadSystemException`).
    - Deep chain (> 32 causes) terminates cleanly without `StackOverflowError`.
  - Report-field tests (`isDeadSystemReportFields`):
    - Matches exact `error.txt` crash report fields (`exception_class = "android.os.DeadSystemRuntimeException"`, `message = "android.os.DeadSystemException"`).
    - Matches pre-API-33 wrapped report (`exception_class = "java.lang.RuntimeException"`, `stack_trace` containing `"Caused by: android.os.DeadSystemException"`).
    - Rejects `"type" = "anr"` reports even if stack trace mentions framework classes.
    - Rejects unrelated `DeadObjectException` and `NullPointerException` crash reports.
    - Rejects empty map.
  - Integration test with `CrashReportManager.install(app)`:
    - Captures the previous default handler, installs `CrashReportManager`, invokes the installed handler on a background thread and main-like path with `DeadSystemRuntimeException` (SDK 33) and `RuntimeException(DeadSystemException())` (SDK 28):
      - Asserts `CrashReportManager.hasPendingReport(app)` is `false` (no report file written).
      - Asserts the previous default handler WAS invoked (clean process termination).
    - Invokes the installed handler with a genuine `IllegalStateException`:
      - Asserts `CrashReportManager.hasPendingReport(app)` is `true` (genuine crashes still recorded) and the previous default handler was invoked.

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/support/CrashReportManager.kt` — Suppress recording of `DeadSystem` crashes
- **What:** Intercept `DeadSystemException` / `DeadSystemRuntimeException` in the installed `UncaughtExceptionHandler` before `writeCrashReport(...)` is called.
- **Key details:**
  - Around lines 256–267 (inside `install(app: Application)`, immediately after `isActivityStoppedTransactionTooLargeCrash(throwable)` and immediately before `if (isEnabled(app))`):
    ```kotlin
    // Suppress crash report recording when Android's system_server itself has died
    // (DeadSystemException / DeadSystemRuntimeException). The OS is restarting/shutting down
    // and the app process cannot recover; delegate to the default handler for clean termination
    // without writing an unactionable crash report.
    if (DeadSystemCrashClassifier.isDeadSystemCrash(throwable)) {
        Log.w(TAG, "Suppressed crash report for Android system_server death: ${throwable.javaClass.name}: ${throwable.message}")
        defaultHandler?.uncaughtException(thread, throwable)
        return@setDefaultUncaughtExceptionHandler
    }
    ```
  - No changes to `installActivityThreadCrashHook()` (lines 2746–2802): `DeadSystemRuntimeException` thrown from `mH.handleMessage(msg)` naturally rethrows to the uncaught exception handler above, avoiding any attempt to keep a dead-system process alive.
  - No changes to `AnrWatchdogThread` or `writeAnrReport`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/support/CrashReportDialogHelper.kt` — Silently discard stale pending `DeadSystem` reports on launch
- **What:** Filter out any pre-existing pending `DeadSystemException` / `DeadSystemRuntimeException` report files on disk before showing the crash report dialog on next launch.
- **Key details:**
  - In `maybeShowCrashReportDialog(activity, lifecycleScope)` (lines 48–71), replace the single-file check with a bounded drain loop guarded by `seenPaths = HashSet<String>()`:
    ```kotlin
    val seenPaths = HashSet<String>()
    while (CrashReportManager.hasPendingReport(app)) {
        val reportFile = CrashReportManager.getPendingReportFile(app) ?: return@launch
        if (!seenPaths.add(reportFile.absolutePath)) return@launch

        val fields = CrashReportManager.parseReport(reportFile)
        val reportType = fields["type"] ?: "crash"
        val fingerprint = fields["fingerprint"] ?: ""

        // Silently discard stale OS system_server death reports saved by older versions.
        if (DeadSystemCrashClassifier.isDeadSystemReportFields(fields)) {
            android.util.Log.w("CrashReport", "Discarding stale DeadSystem crash report: ${reportFile.name}")
            CrashReportManager.deleteReport(reportFile)
            continue
        }

        // Fingerprint deduplication applies ONLY to ANRs (freezes). Crashes ALWAYS display.
        if (reportType == "anr" && fingerprint.isNotEmpty() && CrashReportManager.isFingerprintReported(activity, fingerprint)) {
            CrashReportManager.deleteReport(reportFile)
            continue
        }

        withContext(Dispatchers.Main) {
            showReportDialog(activity, reportFile, reportType, fingerprint, fields, lifecycleScope)
        }
        return@launch
    }
    ```

### `CHANGELOG.md` — Document fix under current version header (no version bump)
- **What:** During `/implement`, add a single batched entry under `## [2.3.9]` → `### Fixed` summarizing suppression of unactionable Android `system_server` death (`DeadSystemException` / `DeadSystemRuntimeException`) crash reports and stale pending report cleanup.

---

## Data Model

No database, SharedPreferences, or JSON report schema changes are required. Existing pending crash report JSON files (`filesDir/crash_reports/*.json` and `cacheDir/crash_reports/*.json`) already contain `type`, `exception_class`, `message`, and `stack_trace` fields parsed by `CrashReportManager.parseReport(file)`.

---

## Dependencies

None. Uses only existing JDK/Kotlin standard library types and the project's already-configured JUnit 4 + Robolectric test dependencies (`testImplementation`). No new third-party libraries, no ProGuard/R8 rule additions, and no string resource additions.

---

## Test Plan

1. **Automated Unit & Integration Tests:**
   - Run `./gradlew :app:testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.support.DeadSystemCrashClassifierTest" --tests "za.kilowatch.ultimatefilemanager.support.LaunchActivityCrashProtectorTest"`
   - Verify all test cases pass on both SDK 33 (`DeadSystemRuntimeException`) and SDK 28 (pre-API-33 `RuntimeException(DeadSystemException())`).
2. **Build Verification:**
   - Run `./gradlew :app:assembleMobileGoogleDebug` (and verify zero Kotlin compilation warnings/errors).
3. **Traceability to Spec:**
   - **FR-01 / NFR-01 / NFR-03:** Verified by `DeadSystemCrashClassifierTest` (direct, wrapped, multi-level, subclass, SDK 28 & SDK 33, cyclic, deep chains).
   - **FR-02 / FR-03 / FR-06:** Verified by `CrashReportManager.install(app)` integration test confirming no file written to `crash_reports/` and `defaultHandler.uncaughtException` invoked.
   - **FR-04:** Verified by `isDeadSystemReportFields` tests + pending report cleanup check.
   - **FR-05:** Verified by negative tests (`DeadObjectException`, `RemoteException`, `NullPointerException`, `IllegalStateException`) and integration test confirming genuine crash still writes report.
   - **NFR-04:** No layouts, dialogs, strings, or Android TV focus code modified.

---

## Risks & Mitigations

- **Risk:** Accidentally suppressing non-system `DeadObjectException` crashes (which share the same inheritance family because `DeadSystemException extends DeadObjectException`).
  - **Mitigation:** Match strictly on `"android.os.DeadSystemException"` and `"android.os.DeadSystemRuntimeException"` walking upward via `superclass`, never matching `"android.os.DeadObjectException"`. Covered explicitly by unit tests.
- **Risk:** `NoClassDefFoundError` on Android API 26–32 if `DeadSystemRuntimeException` is referenced directly at compile time.
  - **Mitigation:** Use string class-name comparison only (zero compile-time reference to `android.os.DeadSystemRuntimeException`). Covered explicitly by `@Config(sdk = [28])` unit test.
- **Risk:** Infinite loop in `CrashReportDialogHelper.maybeShowCrashReportDialog` if a stale `DeadSystem` report file cannot be deleted on a read-only filesystem.
  - **Mitigation:** Track `seenPaths: HashSet<String>` and return immediately if the same file path is encountered twice.
- **Risk:** Infinite loop or `StackOverflowError` on cyclic or deeply nested `Throwable.cause` chains.
  - **Mitigation:** Iterative loop capped at `MAX_CAUSE_DEPTH = 32` with an `IdentityHashMap`-backed visited set. Covered explicitly by unit tests.
