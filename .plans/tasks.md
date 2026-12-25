# Task List: Hide Storage Location Dropdown When Only One Location Exists

## Foundation
- [x] [T001] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageSelectorVisibilityHelper.kt` with pure Kotlin `shouldShowDropdown(distinctPhysicalCount)` and `reconcileSelection(...)` (zero Android framework or `android.util.Log` imports) — blocking dependency for all three screens and unit tests
- [x] [T002] [P] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/StorageSelectorVisibilityHelperTest.kt` covering 0/1/2+ locations, synthetic `"__ALL__"` entry, live mount 1→2, live unmount 2→1 (active vs. inactive), and unchanged refresh; verify the test fails on a broken threshold/fallback before confirming a green pass
- [x] [T003] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageVolumeChangeObserver.kt` (`DefaultLifecycleObserver` combining `StorageEventReceiver` + API 30+ `StorageVolumeCallback` with 400ms debounce) and `StorageDropdownUiHelper` (safe popup dismissal, accessibility hiding, and Android TV D-pad focus handoff before hiding) — blocking dependency for all three Activities

## Feature Implementation
- [x] [T004] Update `app/src/main/res/layout/activity_media_gallery.xml` (`storageSpinnerContainer`) and `app/src/main/res/layout/activity_media_gallery_tv.xml` (`spinnerStorage`) to set initial `android:visibility="gone"` to prevent cold-start/rotation flicker when only one location exists
- [x] [T005] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaGalleryActivity.kt` to wire `StorageSelectorVisibilityHelper`, `StorageVolumeChangeObserver`, and `StorageDropdownUiHelper` (background IO enumeration, dynamic mobile `layoutCategoryChips` top margin, TV focus fallback to adjacent header control, silent fallback + in-flight job cancellation on active-drive unmount, and `onResume` refresh with no redundant reload)
- [x] [T006] Update `app/src/main/res/layout/activity_storage_analyzer.xml` (`cardDrive`) and `app/src/main/res/layout/activity_storage_analyzer_tv.xml` (`spinnerDrive`) to set initial `android:visibility="gone"` and add `android:spinnerMode="dropdown"` on TV `spinnerDrive` per `UFMStandard`
- [x] [T007] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerActivity.kt` to wire `StorageSelectorVisibilityHelper`, `StorageVolumeChangeObserver`, and `StorageDropdownUiHelper` (background IO volume + index enumeration, programmatic selection guard + ID equality check, TV focus fallback, silent fallback + `viewModel.clearReport()` on active-drive unmount, and `onResume` refresh with no redundant reload)
- [x] [T008] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/EmptyFolderCleanerActivity.kt` to wire `StorageSelectorVisibilityHelper`, `StorageVolumeChangeObserver`, and `StorageDropdownUiHelper` in Drive Mode (background IO volume + SAF enumeration, silent fallback + `viewModel.cancelScan()` on active-drive unmount, `onResume` refresh for SAF/volume changes, TV focus fallback, and Folder Mode always hidden)
- [x] [T009] Sweep all flavour resource directories (`app/src/*/res/`, including `app/src/foss/res/` and `app/src/tv/res/`) to confirm no conflicting layout overrides exist for `activity_media_gallery*`, `activity_storage_analyzer*`, or `activity_empty_folder_cleaner*`

## Code Review
- [x] [T010] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval)

## Polish & Testing
- [x] [T011] [P] Run `./gradlew testMobileGoogleDebugUnitTest` and verify all unit tests pass (including `StorageSelectorVisibilityHelperTest`)
- [x] [T012] Run multi-flavour debug builds one command at a time and verify each succeeds:
  - `./gradlew assembleMobileGoogleDebug`
  - `./gradlew assembleTvGoogleDebug`
  - `./gradlew assembleMobileFossDebug`
  - `./gradlew assembleMobileAmazonDebug`
- [x] [T013] Update `CHANGELOG.md` with a single batched `### Fixed` entry under the current top version header (no version bump)
- [x] [T014] Stage all feature changes and planning artifacts (excluding any unrelated dirty submodules) and make a git commit
- [ ] [T015] Run `/reddit` (producing `.plans/reddit-post.md`) — pre-approved; do not pause for approval
