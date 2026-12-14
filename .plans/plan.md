# Implementation Plan: Multi-Selection File Info Location & Recent Files Details

## Goals
Resolve the multi-selection Info/Properties bug where selecting files from different folders displays only the first file's folder path, and make the Recent Files multi-selection Info dialog scrollable with per-file details:
- Show `"Multiple Locations"` in the summary `Location` row whenever selected items reside in two or more distinct parent directories across all multi-selection callers (`RecentFilesActivity`, `FlatViewActivity`, `SearchActivity`, `FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, `NetworkBrowserFragment`).
- Preserve the shared folder path in `Location` when all selected items reside in the same folder.
- In `RecentFilesActivity` mode (`All`, `Documents`, `Images`, `Videos`, `Audio`, `Archives` tabs), make the bottom Info dialog scrollable with a per-file breakdown (capped at 100 items with a `"+N more items"` footer) showing each file's icon, filename, parent folder path, and size + modified date/time.
- Support both Mobile and Android TV (D-pad focus/scrolling and TV contrast standards) across all store flavours (`google`, `amazon`, `foss`).

## Architecture Overview
1. **Pure Location Resolution Helper:** Extract `resolveMultiLocationDisplay(filePaths: List<String>, isNetwork: Boolean): String?` into a pure Kotlin helper (free of `android.util.Log` and `Context` dependencies) so it can be unit-tested with plain JUnit 4. It computes each item's parent directory (handling local paths, `content://` SAF URIs, and network paths) and returns the shared parent path if all items share one parent, or `null` (mapped to `R.string.properties_location_multiple`) if two or more distinct parents exist.
2. **Recent Files Mode Flag on `FilePropertiesBottomSheet`:** Add an optional `isRecentFiles: Boolean = false` parameter to `FilePropertiesBottomSheet.newInstanceForLocalFiles(files, isRecentFiles)` backed by `ARG_IS_RECENT_FILES`. Only `RecentFilesActivity` passes `isRecentFiles = true`; all other callers retain the default `false`.
3. **Scrollable Per-File Breakdown Section:** `dialog_file_properties.xml` already uses `androidx.core.widget.NestedScrollView` as its root. Add a `layoutRecentFilesDetails` section (hidden by default) containing a header, a `LinearLayout` container (`containerRecentFilesList`), and an overflow count label (`txtRecentFilesMoreCount`). When `isRecentFiles && count > 1`, `FilePropertiesBottomSheet` populates up to `MAX_RECENT_DETAIL_ITEMS = 100` `item_property_recent_file.xml` cards and shows `txtRecentFilesMoreCount` if `count > 100`.
4. **Android TV D-Pad & Contrast Support:** On TV (`DeviceUtils.isTvDevice(context)`), each `item_property_recent_file` row is focusable with `@drawable/selector_tv_item_row` (yellow `ufmFocusFill` + `ufm_focus_marker_bar` when focused; `tv_glass_white_10` + `tv_glass_border` when unfocused) and dynamically switches text/icon colors on focus change for high contrast.

## Files to Create
### `app/src/main/res/layout/item_property_recent_file.xml` — Per-file row card for Recent Files multi-selection
- **What:** Compact card layout displaying file icon (`24dp`), filename (bold, `14sp`), parent folder path (`12sp`, `ellipsize="start"`), and size + modified timestamp (`12sp`).
- **Key details:** Uses `@drawable/bg_btn_icon_frosted` by default (overridden to `@drawable/selector_tv_item_row` with `isFocusable = true` on Android TV).

### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/FilePropertiesLocationTest.kt` — Plain JUnit 4 unit tests
- **What:** Unit tests for `resolveMultiLocationDisplay` and `extractParentPath` covering single-folder, multi-folder, network paths, SAF `content://` URIs, root/empty paths, and single-item inputs.

## Files to Modify
### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FilePropertiesBottomSheet.kt`
- **What:**
  - Add `ARG_IS_RECENT_FILES = "arg_is_recent_files"` (`lines 140–150`) and `MAX_RECENT_DETAIL_ITEMS = 100`.
  - Update `newInstanceForLocalFiles(files: List<File>, isRecentFiles: Boolean = false)` (`lines 152–163`) to store `ARG_IS_RECENT_FILES` and only set `ARG_PARENT_PATH` when all files share the same parent.
  - Read `isRecentFiles` in `onCreate` (`lines 202–222`).
  - Replace the `parentPath` logic in `setupWindowsProperties()` (`lines 678–685`) with `resolveMultiLocationDisplay(filePaths, isNetwork)` — falling back to `parentPathArg` only when `filePaths` is empty or single-folder, and displaying `getString(R.string.properties_location_multiple)` whenever `resolveMultiLocationDisplay` returns `null`.
  - Add `populateRecentFilesBreakdown()` called when `isRecentFiles && count > 1` to inflate up to 100 `item_property_recent_file` rows with icon, filename, parent path, formatted size, and formatted modified date/time, plus `txtRecentFilesMoreCount` when `count > 100`.
  - Wire Android TV focus styling (`selector_tv_item_row` + `onFocusChangeListener` text/icon contrast) on each row when `DeviceUtils.isTvDevice(context)` is true, and ensure `NestedScrollView` (`scrollPropertiesRoot`) has vertical scrollbars and D-pad scrollability.

### `app/src/main/res/layout/dialog_file_properties.xml`
- **What:**
  - Add `android:id="@+id/scrollPropertiesRoot"`, `android:scrollbars="vertical"`, and `android:fadeScrollbars="true"` to the root `NestedScrollView` (`lines 2–7`).
  - Add `layoutRecentFilesDetails` (`LinearLayout`, `visibility="gone"`) with divider, `lblRecentFilesDetails`, `containerRecentFilesList`, and `txtRecentFilesMoreCount`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/RecentFilesActivity.kt`
- **What:**
  - Update both `FilePropertiesBottomSheet.newInstanceForLocalFiles(selected)` calls (`line 1229` in `showFileToolsSheet` and `line 1658` in `showTvActionDialog`) to pass `isRecentFiles = true`.

### `app/src/main/res/values/strings.xml`
- **What:** Add new strings (no existing strings modified):
  - `properties_location_multiple` = `"Multiple Locations"`
  - `properties_selected_files_header` = `"Selected Files"`
  - `properties_more_items_count` = `"+%1$d more items"`

## Data Model
No Room database or SharedPreferences changes. Uses existing `Bundle` arguments on `FilePropertiesBottomSheet` plus `ARG_IS_RECENT_FILES: Boolean`.

## Dependencies
None. Uses existing AndroidX `NestedScrollView`, `android.text.format.Formatter`, `SimpleDateFormat`, and existing drawables (`bg_btn_icon_frosted`, `selector_tv_item_row`).

## Test Plan
- **Unit Tests:** Run `./gradlew testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.FilePropertiesLocationTest"` to verify `resolveMultiLocationDisplay` across local, SAF, and network paths.
- **Build Verification:** Run `./gradlew assembleGoogleDebug` (and `./gradlew assembleFossDebug`) to verify all layouts, resources, and Kotlin changes compile cleanly.
- **Manual Verification:**
  - Select 2+ files from different folders in `RecentFilesActivity` (`All` and category tabs) -> verify `Location:` shows `Multiple Locations`, dialog scrolls, and each file's icon, name, path, size, and date are displayed.
  - Select 100+ files in `RecentFilesActivity` -> verify 100 rows render plus `"+N more items"`.
  - Select 2+ files from different folders in `FlatViewActivity` / `SearchActivity` -> verify `Location:` shows `Multiple Locations` without the per-file breakdown.
  - Select 2+ files in the same folder in `FileBrowserActivity` / `NetworkBrowserActivity` -> verify `Location:` shows that folder's path.
  - Verify on Android TV with D-pad navigation that rows highlight with yellow focus fill + dark text and remain readable when unfocused.

## Risks & Mitigations
- **Risk:** `File(safUri).parent` mangles `content://` URIs into `content:/...`. → **Mitigation:** Handle `content://` URIs explicitly via `substringBeforeLast('/', "")` and `Uri.decode` for display.
- **Risk:** `BottomSheetBehavior` intercepts vertical drag/scroll gestures inside `NestedScrollView` when content is tall. → **Mitigation:** `NestedScrollView` cooperates with `BottomSheetBehavior` when `isNestedScrollingEnabled = true` (default) and `STATE_EXPANDED` is set in `onCreateDialog`.
- **Risk:** Missing translations for new strings. → **Mitigation:** Run `python -u translate_strings.py verify` after adding new English strings.
