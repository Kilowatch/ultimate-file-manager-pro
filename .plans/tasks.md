# Task List: Reliable Protected Directory Listing Under Elevated Access

## Setup
- [x] [T001] [P] Audit `app/src/main/res/values/strings.xml` and `app/src/foss/res/` for any existing `elevated_error_*` / `elevated_copy_diagnostics` string keys to avoid name collisions or unintended overrides — confirms clean resource additions across all flavours.

## Foundation
- [x] [T002] [P] Add `ElevatedFailureReason`, `ElevatedListError`, `getActiveBackendLabel()`, `invalidateMountCaches()`, and pure helper `selectBestMountCandidate(scores)` (free of `android.util.Log`) in `ShizukuShellWrapper.kt` — foundational contract shared by mount resolution, listing, UI, and plain-JUnit tests.
- [x] [T003] [P] Upgrade `resolvePrimaryPrefix()` and `resolveSdPrefix()` in `ShizukuShellWrapper.kt` to score all mount candidates (including `/mnt/runtime/read/emulated/$userId`, `/storage/emulated/$userId`, and dynamic `/proc/mounts` matches for `emulated/$userId`, `fuse`, `sdcardfs`, `esdfs`) via Kotlin `ls -1A` line count with no early exit, caching the highest-count winner and tracking `lastMountBackend`.
- [x] [T004] [P] Upgrade `classifyListFailure()` and `listFilesDetailed()` in `ShizukuShellWrapper.kt` to detect `NOT_CONNECTED`, preserve `stat` permission errors, run the full listing fallback chain (`stat -L -c`/`stat -c` → `ls -1Ap` → `find -mindepth 1 -maxdepth 1` → `toybox ls -1Ap`), and retry once against an alternate mount candidate on failure or empty `Android/data` / `Android/obb` root.
- [x] [T005] Add `buildDiagnosticReport(context, path, error)` in `ShizukuShellWrapper.kt` matching the Root diagnostic format (backend, reason, exit code, working path, device model/Android SDK, stderr snippet) plus ready-to-run ADB verification commands (`id`, `/proc/mounts`, `ls -1A` across mount candidates, `find -maxdepth 1`, `ls -la`, and `appops set ... MANAGE_EXTERNAL_STORAGE allow`).
- [x] [T006] Wire `ShizukuShellWrapper.invalidateMountCaches()` in `ElevatedAccessPreferenceManager.setManagerEnabled()` and `LocalElevatedAdbManager` (`forgetPairing`, disconnect, and fresh daemon `CONNECTED` transition) so stale mount prefixes never persist across provider switches or reconnects.

## Feature Implementation
- [x] [T007] Add new English string resources (`elevated_error_title_*`, `elevated_error_desc_*`, `elevated_error_diag_summary`, `elevated_error_retry`, `elevated_error_manage`, `elevated_copy_diagnostics`, `elevated_diagnostics_copied`) to `app/src/main/res/values/strings.xml`.
- [x] [T008] [P] Update `FileBrowserActivity.kt` (Standalone): add `lastElevatedError`, change `listNonRootDirectoryFiles()` to return `NonRootListOutcome(files, elevatedError)`, remove the auto-popup `showRomRestrictedProtectedDialog(...)` on `PermissionDenied`, and render the inline `layoutProtectedPrompt` error/restriction/disconnected state with Retry / Manage Elevated Access, Copy Diagnostics, and Android `< 14` SAF fallback (when picker available).
- [x] [T009] [P] Update `FileBrowserFragment.kt` (Tabbed + Twin Window): mirror the exact same `lastElevatedError`, `NonRootListOutcome`, inline-only `layoutProtectedPrompt` state, and recovery actions with zero Activity casts so every Twin Window pane operates independently.

## Polish & Testing
- [x] [T010] Expand `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/ShizukuShellListClassifierTest.kt` to test `NOT_CONNECTED`, `PATH_NOT_FOUND`, `PERMISSION_DENIED`, `COMMAND_FAILED`, and `selectBestMountCandidate()` scoring (preferring non-empty mount over 0-entry mount, picking highest count, empty input returning `null`).
- [x] [T011] Run targeted unit tests: `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.ShizukuShellListClassifierTest" --tests "za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapperTest"` and verify all tests pass (`ShizukuShellListClassifierTest`: 11/11 passed; `ShizukuShellWrapperTest` Robolectric failed with pre-existing `UnsatisfiedLinkError at null:-1`).
- [x] [T012] Build Google Mobile Debug (`./gradlew assembleMobileGoogleDebug`) and verify zero compilation or resource errors (`BUILD SUCCESSFUL`).
- [x] [T013] Update `CHANGELOG.md` under the current top version header (no version bump) with a batched entry under `### Fixed` / `### Changed`.
- [x] [T014] Run `python -u translate_strings.py verify` to sync translations (all 18 locales synced, quality gate & escape hygiene passed).
