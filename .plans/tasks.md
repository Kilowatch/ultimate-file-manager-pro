# Task List: Suppress Unactionable Android System-Server Death (`DeadSystemException`) Crash Reports

## Foundation
- [x] [T001] [P] Create pure-Kotlin `app/src/main/java/za/kilowatch/ultimatefilemanager/support/DeadSystemCrashClassifier.kt` with `isDeadSystemCrash(throwable: Throwable?)` (class-name superclass matching for `android.os.DeadSystemException` and `android.os.DeadSystemRuntimeException`, bounded to `MAX_CAUSE_DEPTH = 32` with `IdentityHashMap` cycle guard, zero `android.util.Log` or compile-time API-33 references) and `isDeadSystemReportFields(fields: Map<String, String>)` — blocking dependency for crash handler, dialog cleanup, and tests.

## Feature Implementation
- [x] [T002] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/support/CrashReportManager.kt` (`install(app: Application)`) to check `DeadSystemCrashClassifier.isDeadSystemCrash(throwable)` before `writeCrashReport(...)`, log a concise `Log.w` diagnostic, skip report writing, and delegate directly to `defaultHandler?.uncaughtException(thread, throwable)` for clean process termination (keeping `installActivityThreadCrashHook()` unchanged).
- [x] [T003] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/support/CrashReportDialogHelper.kt` (`maybeShowCrashReportDialog(...)`) to replace the single-file check with a `seenPaths`-guarded drain loop that silently deletes stale pending `DeadSystem` crash reports (`DeadSystemCrashClassifier.isDeadSystemReportFields(fields)`) and already-reported ANRs before showing the dialog for any remaining genuine report.
- [x] [T004] [P] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/support/DeadSystemCrashClassifierTest.kt` (Robolectric + JUnit 4) covering SDK 33 (`DeadSystemRuntimeException`) and SDK 28 (`RuntimeException(DeadSystemException())`), direct/wrapped/nested/subclass positive cases, negative cases (`null`, `DeadObjectException`, `RemoteException`, `NullPointerException`, `IllegalStateException`, message-only `RuntimeException`), cyclic and deep (>32) cause chains, `isDeadSystemReportFields` positive/negative cases, and `CrashReportManager.install(app)` integration (verifying zero report written + `defaultHandler` invoked for `DeadSystem`, and report written + `defaultHandler` invoked for genuine crashes). Verify the `CrashReportManager` integration regression test fails if the `DeadSystem` guard is bypassed before trusting the green pass.

## Code Review
- [x] [T005] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval).

## Polish & Testing
- [x] [T006] Run unit tests: `./gradlew :app:testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.support.DeadSystemCrashClassifierTest" --tests "za.kilowatch.ultimatefilemanager.support.LaunchActivityCrashProtectorTest"` and verify all tests pass.
- [x] [T007] Build Mobile Google Debug APK (`./gradlew :app:assembleMobileGoogleDebug`) and verify zero compilation errors.
- [x] [T008] Update `CHANGELOG.md` with a single batched entry under `## [2.3.9]` → `### Fixed` (no version bump).
- [x] [T009] Stage all feature and planning changes (excluding unrelated dirty submodules and untracked `error.txt`) and make a git commit.
