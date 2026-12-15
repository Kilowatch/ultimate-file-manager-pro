# Task List: Duplicate Finder & Storage Analyzer Enhancements (Issue #81)

## Setup
- [x] [T001] [P] Add all new translatable English strings (detection method labels, size filter presets, MB/GB/TB units, custom size validation errors, file details & actions labels, re-index status strings, empty-filter state) to `app/src/main/res/values/strings.xml`.
- [x] [T002] Check all flavour resource overrides (`app/src/foss/res/`, `app/src/tv/res/`) for any analyzer/duplicate layout, drawable, or string overrides and confirm no stale overrides conflict.

## Foundation
- [x] [T003] [P] Create `PerceptualImageHasher.kt` in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/` implementing offline 64-bit dHash (`9x8` grayscale downsample via `BitmapFactory`), Hamming distance (`<= 8`), similarity percentage, and `SafTreeManager.openInputStream` support.
- [x] [T004] [P] Add `getAllNonDirFilesForStorage(storageId: String): List<FileIndex>` (and folder-scoped query if needed) to `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/FileIndexDao.kt`.
- [x] [T005] [P] Extend `DuplicateRetentionManager.kt` to persist `KEY_DETECTION_METHOD` (default `SIZE_AND_NAME`) and `KEY_MIN_SIZE_BYTES` (default `0L`) in `prefs_duplicate_retention` (already backed up by `SettingsBackupManager`).
- [x] [T006] [P] Update `StorageAnalyzerEngine.kt` to add `DuplicateDetectionMethod` (`SIZE_AND_NAME`, `CONTENT_HASH`, `PERCEPTUAL_SIMILARITY`), extend `DuplicateGroup` with `detectionMethod` and `similarityPercent`, and implement method-dispatching + `ensureActive()` cancellation + progress callbacks for both storage-wide and folder-scoped scans.

## Feature Implementation
- [x] [T007] Create `UFMStandard` glassmorphic dialog layouts `dialog_duplicate_custom_size.xml` and `dialog_duplicate_custom_size_tv.xml` (decimal `TextInputLayout` + `MB/GB/TB` unit selector + embedded stacked buttons + TV Focused/Selected/Unfocused states).
- [x] [T008] Create `UFMStandard` glassmorphic dialog layouts `dialog_duplicate_file_actions.xml` and `dialog_duplicate_file_actions_tv.xml` (file name, scrollable/copyable full path, formatted & exact byte size, modified date, match context, Open File, Open Containing Folder, Delete File, Cancel + TV focus/readability states).
- [x] [T009] [P] Create `DuplicateCleanerUiHelper.kt` in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/` implementing `filterGroupsByMinSize`, `showCustomSizeDialog` (decimal validation rejecting `<= 0` and overflow), and `showFileActionsDialog` (Open File via `ProtectedFileOpener`, Open Containing Folder via `FileBrowserActivity`, single-file Delete with confirmation).
- [x] [T010] Update `item_analyzer_duplicate_file.xml` and `item_analyzer_duplicate_file_tv.xml` to add a dedicated Info/Actions icon button (`btnDupFileInfo`) with proper TV D-pad focusability (`selector_tv_icon_btn`) without breaking row-tap checkbox toggle.
- [x] [T011] Update `AnalyzerDuplicateAdapter.kt` to wire `btnDupFileInfo` click and row long-press to `onFileInfoClick`, add `reconcileSelectionWithVisibleGroups(...)` so hidden/filtered-out files are never bulk-deleted, and display perceptual similarity badge when applicable.
- [x] [T012] Update `StorageAnalyzerViewModel.kt` to add `detectionMethod`, `minSizeBytes`, `scanProgress`, `isReindexing`, `setDetectionMethod(...)`, `setMinSizeBytes(...)`, `cancelDuplicateScan()`, and `reindexAndAnalyze(storageId, storagePath, storageType)`.
- [x] [T013] Update `FolderDuplicateFinderViewModel.kt` to add `detectionMethod`, `minSizeBytes`, `scanProgress`, `setDetectionMethod(...)`, `setMinSizeBytes(...)`, and explicit `scanJob` cancellation (`cancelScan()`).
- [x] [T014] Update `activity_storage_analyzer.xml`, `activity_storage_analyzer_tv.xml`, and `fragment_analyzer_list.xml` to add `btnReindex` (`ic_refresh`) in the Storage Analyzer toolbar, inline detection method & minimum size filter controls (`layoutDuplicateFilters`), and scan cancel button in `layoutVerifying`.
- [x] [T015] Update `StorageAnalyzerActivity.kt` to wire `btnReindex`, inline detection method & size filter controls in `DuplicatesTabFragment`, cancellable scan progress, empty-filter state with quick reset, `DuplicateCleanerUiHelper.showFileActionsDialog(...)`, and TV D-pad navigation across all new controls.
- [x] [T016] Update `activity_folder_duplicate_finder.xml` and `activity_folder_duplicate_finder_tv.xml` to add inline detection method & minimum size filter controls (`layoutDuplicateFilters`) and scan cancel button in `layoutVerifying` with TV Focused/Selected/Unfocused compliance.
- [x] [T017] Update `FolderDuplicateFinderActivity.kt` to wire inline detection method & size filter controls, cancellable scan progress, empty-filter state, `DuplicateCleanerUiHelper.showFileActionsDialog(...)`, and `hasDeletedFiles` / `RESULT_OK` updates on single-file delete.

## Polish & Testing
- [x] [T018] Add JVM unit tests in `app/src/test/` covering `PerceptualImageHasher` (Hamming distance, similarity %, image extension filtering), `DuplicateCleanerUiHelper.filterGroupsByMinSize` (group dissolution & selection reconciliation), and `StorageAnalyzerEngine` `SIZE_AND_NAME` grouping.
- [x] [T019] Run unit tests (`./gradlew testGoogleDebugUnitTest`) and build Mobile & TV/FOSS variants one by one (`./gradlew assembleGoogleDebug`, `./gradlew assembleFossDebug`) to verify compilation and tests pass.
- [x] [T020] Run `python -u translate_strings.py verify` to sync translations for all new English strings.
