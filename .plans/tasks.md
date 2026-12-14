# Task List: Multi-Selection File Info Location & Recent Files Details

## Setup
- [x] [T001] [P] Add new English string resources (`properties_location_multiple`, `properties_selected_files_header`, `properties_more_items_count`) to `app/src/main/res/values/strings.xml` — required by layouts and `FilePropertiesBottomSheet` (no existing strings modified).
- [x] [T002] Verify no conflicting overrides exist for `dialog_file_properties.xml` or `properties_*` strings across all flavour source sets (`app/src/foss/res/`, `app/src/amazon/res/`, `app/src/google/res/`).

## Foundation
- [x] [T003] [P] Implement pure location resolution helpers (`extractParentPath(path, isNetwork)` and `resolveMultiLocationDisplay(filePaths, isNetwork)`) in `FilePropertiesBottomSheet.kt` (free of `android.util.Log` / `Context`) handling local filesystem paths, SAF `content://` URIs, and network paths.
- [x] [T004] Add `ARG_IS_RECENT_FILES` (`isRecentFiles: Boolean = false`) and `MAX_RECENT_DETAIL_ITEMS = 100` to `FilePropertiesBottomSheet.kt`, and update `newInstanceForLocalFiles(files, isRecentFiles = false)` so `ARG_PARENT_PATH` is only set when all files share the same parent.

## Feature Implementation
- [x] [T005] Create `app/src/main/res/layout/item_property_recent_file.xml` for a single file row (icon, filename, parent folder path, size + modified date/time) using `@drawable/bg_btn_icon_frosted`.
- [x] [T006] Update `app/src/main/res/layout/dialog_file_properties.xml` to add `android:id="@+id/scrollPropertiesRoot"`, `android:scrollbars="vertical"`, `android:fadeScrollbars="true"` on the root `NestedScrollView`, and add `layoutRecentFilesDetails` (`visibility="gone"`) with divider, `lblRecentFilesDetails`, `containerRecentFilesList`, and `txtRecentFilesMoreCount`.
- [x] [T007] [P] Update `FilePropertiesBottomSheet.kt` multi-selection branch (`setupWindowsProperties()`) to use `resolveMultiLocationDisplay(filePaths, isNetwork)` for `txtLocationValue` (displaying `R.string.properties_location_multiple` when `null`) and call `populateRecentFilesBreakdown()` when `isRecentFiles && count > 1` (capped at 100 items with `txtRecentFilesMoreCount` for overflow).
- [x] [T008] Add Android TV D-pad focus and contrast handling in `FilePropertiesBottomSheet.kt` for `item_property_recent_file` rows (`selector_tv_item_row`, `isFocusable = true`, focus-change dark/white text & icon contrast) and D-pad vertical scrolling on `scrollPropertiesRoot`.
- [x] [T009] Update both `FilePropertiesBottomSheet.newInstanceForLocalFiles(selected)` calls in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/RecentFilesActivity.kt` (mobile `showFileToolsSheet` and TV `showTvActionDialog`) to pass `isRecentFiles = true`.

## Polish & Testing
- [x] [T010] [P] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/FilePropertiesLocationTest.kt` (plain JUnit 4) covering same-folder, multi-folder, network, SAF `content://` URI, empty/root, and single-item cases; verify the test fails against the old first-item-parent behavior before trusting the green pass.
- [x] [T011] Run unit tests (`./gradlew testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.FilePropertiesLocationTest"`) and verify builds one by one (`./gradlew assembleGoogleDebug`, then `./gradlew assembleFossDebug`).
- [x] [T012] Run `python -u translate_strings.py verify` to sync translations.
