# Code Review: Suppress Unactionable Android System-Server Death (`DeadSystemException`) Crash Reports

## Summary
Audited all created and modified files (`DeadSystemCrashClassifier.kt`, `CrashReportManager.kt`, `CrashReportDialogHelper.kt`, and `DeadSystemCrashClassifierTest.kt`) against Kotlin correctness, coroutine/lifecycle safety, Android API-level compatibility, UFM conventions, security hygiene, and unit test standards. The implementation is minimal, well-isolated, API-safe across SDK 26–37, and strictly preserves genuine crash reporting and clean process termination. One minor consistency improvement was identified and applied immediately.

## Findings

### 🔴 Critical
None.

### 🟠 Major
None.

### 🟡 Minor
- **[CrashReportDialogHelper.kt:61]** `val reportType = fields["type"] ?: "crash"` did not normalize blank strings (`""`) to `"crash"`, unlike `DeadSystemCrashClassifier.isDeadSystemReportFields` (`fields["type"].orEmpty().ifBlank { "crash" }`). — *Applied fix:* Normalized to `fields["type"].orEmpty().ifBlank { "crash" }` for consistent handling of blank `type` fields.

### 🔵 Suggestions
None.

## Checklist Coverage
- **Kotlin Correctness:** Clean — zero `!!`, explicit nullable handling, cycle-safe `IdentityHashMap` + depth-32 bounded loop, pure-Kotlin classifier with zero `android.util.Log`.
- **Coroutines & Flow:** Clean — `CrashReportDialogHelper.maybeShowCrashReportDialog` continues executing file I/O on `Dispatchers.IO` and UI presentation on `Dispatchers.Main`; drain loop is bounded by `seenPaths: HashSet<String>` to prevent infinite loops on undeletable files.
- **XML Views, Layouts & UFMStandard:** N/A — no layouts, dialogs, strings, or Android TV focus code modified.
- **Android Lifecycle & Architecture:** Clean — `CrashReportManager.install(app)` delegates directly to `defaultHandler?.uncaughtException(thread, throwable)` for clean process teardown when `system_server` is dead rather than attempting to resume `Looper.loop()`.
- **Performance:** Clean — zero overhead on normal execution paths; classifier runs only on uncaught exceptions or pending report check at launch.
- **UFM Conventions, Flavours & R8:** Clean — `app/src/main` covers Mobile & Android TV across Google Play, Amazon, and FOSS; matches only unobfuscated Android framework class names (`android.os.DeadSystemException`, `android.os.DeadSystemRuntimeException`), requiring zero R8 keep rules.
- **Security Check Gate:** Clean — no hardcoded credentials, no new permissions/network/Intent surfaces, no sensitive user data logged, and file deletion is restricted to app-private `crash_reports/` files.
- **Tests:** Clean — 17 plain-JUnit-4 tests in `DeadSystemCrashClassifierTest` covering real Android SDK class hierarchies (`DeadSystemException` vs `DeadObjectException` vs `RemoteException`), direct/wrapped/nested/subclass causes, cyclic/deep chains, and pending report fields; red-to-green verification confirmed 7 tests fail when the classifier match is bypassed.

## Verdict
Approve (minor consistency fix applied).
