# Task List: Storage Analyzer Contrast Corrections & `.nomedia` Duplicate Exclusion (Issue #106)

## Foundation
- [x] [T001] [P] Update `ThemeHelper.kt` (`applyAdaptiveActivityInk` in `tintTransparentSubtree` and `walk`) to skip `MaterialButton`, `Chip`, and non-`CompoundButton` `Button` subclasses so Custom Canvas light wallpapers never overwrite button/FAB/chip text colors — direct root cause of Issue #106's black text.
- [x] [T002] [P] Update `app/src/main/res/values-night-v31/themes.xml` to add missing `colorOnPrimary` and `colorOnPrimaryContainer` (`@color/ufm_on_primary`) inside `Theme.UltimateFileManager`, restoring parity with `values-night/themes.xml`.
- [x] [T003] [P] Update `app/src/main/res/drawable/bg_tv_reindex_option_card.xml` to add the missing 3-state `state_selected="true"` / `state_checked="true"` item (`?attr/ufmFocusAccentSurface` fill + 2dp `?attr/ufmFocusAccent` stroke) matching `selector_tv_button.xml`.
- [x] [T004] Create `app/src/main/res/layout/item_drive_spinner_tv.xml` using `@drawable/selector_tv_button_yellow`, `@color/selector_tv_button_text_yellow`, and `@color/selector_tv_icon_tint_yellow` with `duplicateParentState="true"` for TV drive picker dropdown rows.

## Feature Implementation — Mobile & Shared Contrast Fixes
- [x] [T005] [P] Update `DuplicateCleanerUiHelper.kt` (`bindFilterBar` and `applyTvActionButtonStyle`):
  - Resolve `?attr/colorOnPrimary` (with luminance contrast fallback) instead of hardcoded `Color.WHITE` for active mobile Detection and Min Size chips.
  - Set `btn.iconTint` to `@color/tv_button_text_selector` (or `@color/selector_tv_danger_button_text` when `danger = true`) inside `applyTvActionButtonStyle` so TV action button icons invert properly on yellow focus.
- [x] [T006] Update `app/src/main/res/layout/fragment_analyzer_list.xml`:
  - Replace hardcoded `@android:color/white` with `?attr/colorOnPrimary` on `btnResetDupFilter` and `btnSelectAllDuplicates` (text and `iconTint`).
  - Add `android:clipChildren="false"` and `android:clipToPadding="false"` (with vertical padding) to both filter `HorizontalScrollView`s so TV `-6dp` focus glow is not clipped.
- [x] [T007] Update `app/src/main/res/layout/sheet_duplicate_safety.xml`, `dialog_duplicate_strategy.xml`, and `dialog_duplicate_completion.xml`:
  - Fix `btnDeleteAnyway` in `sheet_duplicate_safety.xml` to use high-contrast `@color/white` text (instead of inheriting dark `?attr/colorOnPrimary` on red `?attr/ufmStatusError` in Dark themes).
  - Replace hardcoded `@android:color/white` with `?attr/colorOnPrimary` on `btnConfirmStrategy` and `btnCompletionDone`.
- [x] [T008] Update `app/src/main/res/layout/activity_folder_duplicate_finder.xml` and `FolderDuplicateFinderActivity.kt`:
  - Replace hardcoded `@android:color/white` with `?attr/colorOnPrimary` on `btnResetDupFilter` and `btnSelectAllDuplicates` (text + `iconTint`).
  - Update `FolderDuplicateFinderActivity.kt` active scope toggle buttons (`btnScopeThisFolder` / `btnScopeAcrossStorage`) to use resolved `?attr/colorOnPrimary` instead of hardcoded `@color/white` on mobile.

## Feature Implementation — Android TV 3-State Compliance
- [x] [T009] [P] Update `app/src/main/res/layout/activity_storage_analyzer_tv.xml` and `StorageAnalyzerActivity.kt`:
  - Fix `tabLayout` 3-state text color (`@color/tv_button_text_selector` via `tabTextColors`) and remove the brittle `OnFocusChangeListener` text-color override in `setupTvFocus()`.
  - Update `fabDeleteDuplicates` in `activity_storage_analyzer_tv.xml` to use danger/frosted TV styling (`selector_tv_button_danger` + `selector_tv_danger_button_text`) with `focusableInTouchMode="false"`, and ensure mobile `fabDeleteDuplicates` uses contrast-checked ink for `?attr/ufmDenied` across all themes/Colorblind palettes.
  - Update TV `dispatchKeyEvent` (`KEYCODE_DPAD_DOWN` from `tabLayout`) so `TAB_DUPLICATES` routes focus into `layoutDuplicateFilters` / `layoutDuplicateControls` before `recyclerAnalyzerList`.
  - Inflate `R.layout.item_drive_spinner_tv` in the drive spinner adapter when `isTv == true`.
  - Fix `OverviewTabFragment.bindReport()` so TV category icons use a 2-state `ColorStateList` (`state_focused` -> `ufmFocusFillText`, default -> `focusAccent`) instead of overwriting `selector_tv_storage_category_icon_tint` with a single static color.
- [x] [T010] Update TV layouts `fragment_analyzer_overview_tv.xml`, `dialog_duplicate_strategy_tv.xml`, `dialog_duplicate_completion_tv.xml`, and `sheet_duplicate_safety_tv.xml`:
  - Give `layoutUsageSummary` in `fragment_analyzer_overview_tv.xml` `@drawable/selector_tv_storage_category_bg` + state-list text colors with `duplicateParentState="true"`.
  - Add `android:duplicateParentState="true"` on inner `FrameLayout`/`LinearLayout` wrappers inside the three strategy cards in `dialog_duplicate_strategy_tv.xml`, style `checkRememberStrategy` with TV focus selector + `tv_button_text_selector`, and fix hero icon tint (`@color/tv_icon_tint`) in both `dialog_duplicate_strategy_tv.xml` and `dialog_duplicate_completion_tv.xml`.
  - Update `btnCancel` in `sheet_duplicate_safety_tv.xml` to use `android:textColor="@color/tv_button_text_selector"` and `android:focusable="true"`.
- [x] [T011] Update `AnalyzerDuplicateAdapter.kt`, `AnalyzerJunkOldAdapter.kt`, and `AnalyzerRecommendationAdapter.kt` for TV readability:
  - Apply 2-state focused `ColorStateList` (`state_focused` -> `?attr/ufmFocusFillText`, default -> badge/risk color) on TV duplicate badges (`txtDupPreservedBadge`, `txtDupLocationBadge`) and TV recommendation risk badge (`txtRisk`).
  - Use `@color/tv_text_secondary` for section headers in `AnalyzerJunkOldAdapter.kt` when `isTv == true`.

## Feature Implementation — Unconditional `.nomedia` Duplicate Exclusion
- [x] [T012] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/FileIndexDao.kt` to add `AND LOWER(filename) != '.nomedia'` to all duplicate & image-candidate queries (`getDuplicates`, `getDuplicateGroups`, `getFilesForHash`, `getFilesForHashes`, `getDuplicateGroupsForFolder` outer + inner subquery, `getFilesForHashesInFolder`, `getSizeNameDuplicateCandidates` outer + inner subquery, `getImageFilesForStorage`, `getImageFilesInFolder`).
- [x] [T013] [P] Update `StorageAnalyzerEngine.kt` and `PerceptualImageHasher.kt`:
  - Add pure-Kotlin `StorageAnalyzerEngine.isNomediaFileName(filename: String)` and `StorageAnalyzerEngine.isExcludedDuplicateFile(file: FileIndex)` helpers (with path basename fallback, zero `android.util.Log` calls) and pure-Kotlin grouping helper for unit testing.
  - Filter out excluded `.nomedia` files before grouping/hashing in `buildSizeAndNameGroups`, `buildPerceptualImageGroups`, `buildDuplicateGroups`, and `buildDuplicateGroupsForFolder`.
  - Guard `PerceptualImageHasher.isSupportedImage(filename, mimeType)` to return `false` for `.nomedia` (case-insensitive).
- [x] [T014] Add plain JVM JUnit 4 unit tests in `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/DuplicateEnhancementsTest.kt` covering `.nomedia` exclusion (case variations `.nomedia`/`.NOMEDIA`/`.NoMedia`, 0-byte vs. 84-byte files, non-`.nomedia` dot-files like `.info` still detected, `PerceptualImageHasher.isSupportedImage(".nomedia", "image/jpeg") == false`, and all-`.nomedia` input returning empty list), and confirm the assertions catch the unfixed behavior before passing green.

## Code Review
- [x] [T015] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval).

## Polish & Testing
- [x] [T016] Sweep all flavour resource directories (`app/src/*/res/`, especially `app/src/foss/res/`) to confirm no stale overrides shadow any modified `app/src/main/res/` resources.
- [ ] [T017] Run unit tests: `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.DuplicateEnhancementsTest"` and `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionTest"`.
- [ ] [T018] Verify Gradle debug builds one variant at a time:
  - `./gradlew assembleMobileGoogleDebug`
  - `./gradlew assembleMobileFossDebug`
  - `./gradlew assembleTvGoogleDebug`
- [ ] [T019] Update `CHANGELOG.md` under the current top version header (`### Fixed`) with a batched summary of the Storage Analyzer contrast fixes, Android TV readability fixes, and `.nomedia` duplicate exclusion (no version bump).
