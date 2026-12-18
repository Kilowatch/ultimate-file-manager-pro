# Implementation Plan: Granular List Item Metadata Visibility Options (Issue #88)

## Goals
Implement the five independent metadata visibility toggles defined in `.plans/spec.md` and refined in `.plans/clarifications.md` — three for folders (Item Count, Size, Last Modified) and two for files (Size, Last Modified), all defaulting to **ON** — across Mobile and Android TV, all store flavours (Google Play, Amazon, FOSS / F-Droid), all browser modes (Standalone, Tabbed, Twin Window), Local/SAF and Network/Cloud browsers, and Flat View.

Success matches `.plans/spec.md` & `.plans/clarifications.md`:
- A single dedicated `ListMetadataSettingsActivity` with a **live example preview at the top for both a Folder row and a File row**, updating instantly as any of the 5 toggles is changed.
- Both **Display Settings** (`SettingsActivity`) and the **View Mode dialog** (`ViewModeManager.showSelectionDialog`) open this same Activity.
- Zero leading, trailing, or double separators across all 8 folder combinations (`2³`) and 4 file combinations (`2²`), preserving existing separators (`·` for local & network folders, `•` for network files and Flat View).
- Subtitle row collapses (`View.GONE`) cleanly when all visible segments (and any storage label / search relative path) are empty.
- Storage labels and search `relativePath` remain visible independently of the 5 toggles.
- Grid views remain untouched (their layouts already keep `txtFileInfo` / `txtFileSize` at `0dp × 0dp` `GONE`).
- Returning to any browser from `ListMetadataSettingsActivity` updates the list immediately via `onResume()` snapshot check.
- All five preferences persisted in SharedPreferences and registered in `SettingsBackupManager` (missing keys in older backups default to `true`).
- Android TV D-pad focus, selected/checked (unfocused), and unfocused readability standards met in `ListMetadataSettingsActivity`, `SettingsActivity`, and `ViewModeManager.showSelectionDialog` (respecting Colorblind Palette).

## Architecture Overview
1. **Single Preference Manager + Pure Formatter Helper:**
   - `ListMetadataPreferenceManager` (SharedPreferences `"list_metadata_prefs"`, 5 boolean keys defaulting to `true`, plus 5-bit `snapshot(context): Int`).
   - `ListMetadataFormatter` — pure Kotlin helper (zero `android.util.Log` or Android framework dependencies so it runs cleanly under plain JUnit) that joins visible non-blank segments with the caller's separator (`" · "` or `" • "`) and returns `""` when nothing is visible.
2. **Dedicated Settings Screen with Live Preview:**
   - One Activity class `ListMetadataSettingsActivity.kt` with **two layouts**:
     - `res/layout/activity_list_metadata_settings.xml` (Mobile)
     - `res/layout/activity_list_metadata_settings_tv.xml` (Android TV)
   - Matches existing settings screens (e.g., `FontSizeActivity`, `ColorblindActivity`), including `attachBaseContext` (`LocaleHelper`/`LocaleManagerWrapper`) and `EdgeToEdge.enable(this)` + window inset handling.
   - **Top Live Preview Card:** Renders one sample **Folder** row (e.g., `Documents` / `12 items · 245 MB · Dec 18, 2026`) and one sample **File** row (e.g., `Report.pdf` / `Dec 18, 2026` + `4.2 MB`) formatted through `ListMetadataFormatter` and updated immediately on every toggle (including collapsing the subtitle line when all segments for that item type are OFF).
   - **Controls Below Preview:** Grouped **Folder Metadata** (3 toggles) and **File Metadata** (2 toggles), plus a subtle Reset to Defaults button if consistent with sibling settings screens (optional; all 5 ON).
3. **Dual Entry Points (Both Open the Same Activity):**
   - **Display Settings (`SettingsActivity`):** One clickable row/card ("List Item Metadata") launching `ListMetadataSettingsActivity` in both Mobile and TV layouts.
   - **View Mode Dialog (`ViewModeManager.showSelectionDialog`):** One clickable row/card ("Customize List Metadata…") below the Grid Large card in both `dialog_select_view_mode.xml` and `dialog_select_view_mode_tv.xml` that dismisses the dialog and launches `ListMetadataSettingsActivity`.
   - Because returning from `ListMetadataSettingsActivity` always calls `onResume()` on the host browser Activity/Fragment, all 4 browsers simply check `ListMetadataPreferenceManager.snapshot(this)` in `onResume()` and call `notifyDataSetChanged()` when changed — no extra callback plumbing across the 9 `showSelectionDialog` call sites!
4. **Unified Adapter Application:**
   - `FileAdapter` (local & SAF): update `bindMetadataOnly` (line 1180), folder list binding (line 1529), and file list binding (lines 1601–1606 & 1625–1630). Keep `storageLabels` and `relativePath` always visible. Collapse `txtInfo` / `txtSize` to `View.GONE` when empty.
   - `NetworkFileAdapter` (SMB / FTP / SFTP / WebDAV / Cloud): update `bindMetadataOnly` (line 811), folder list binding (line 1176, `" · "`), and file list binding (line 1213, `" • "`). Collapse `txtDetails` to `View.GONE` when empty.
   - `FlatViewAdapter` (Flat View): update `FileViewHolder.bind` (lines 239–241, `" • "`). Collapse `txtFileInfo` to `View.GONE` when empty.
5. **Backup & Restore:**
   - Register `ListMetadataPreferenceManager.PREFS_NAME` in `SettingsBackupManager.getAvailableBackupItems(...)` and `parseBackupContent(...)`.
6. **Resource Flavour Sweep:**
   - Verified `app/src/foss/res/layout/` and `app/src/tv/res/` contain no overrides for `activity_settings*`, `dialog_select_view_mode*`, or `item_file*`. All XML changes target `app/src/main/res/`.

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ListMetadataPreferenceManager.kt`
- **What:** Singleton SharedPreferences manager for the 5 metadata visibility toggles.
- **Key details:**
  - `const val PREFS_NAME = "list_metadata_prefs"`
  - Keys (all default `true`): `folder_show_item_count`, `folder_show_size`, `folder_show_last_modified`, `file_show_size`, `file_show_last_modified`.
  - Getters/setters for all 5 keys + `fun snapshot(context: Context): Int` (5-bit bitmask for cheap `onResume()` change detection).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ListMetadataFormatter.kt`
- **What:** Pure Kotlin formatter (no Android imports / no `Log`) for assembling metadata subtitles with zero stray or double separators.
- **Key details:**
  - `fun formatFolderSubtitle(storageLabel: String?, itemCountText: String?, showItemCount: Boolean, sizeText: String?, showSize: Boolean, dateText: String?, showDate: Boolean, separator: String = " · "): String`
  - `fun formatFileSubtitle(storageLabel: String?, sizeText: String?, showSize: Boolean, dateText: String?, showDate: Boolean, separator: String = " · "): String`
  - Drops null/blank/disabled segments before `joinToString(separator)`. Returns `""` when nothing is visible.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ListMetadataSettingsActivity.kt`
- **What:** Single Activity class (Mobile + TV via dual layouts) for configuring the 5 metadata visibility toggles with a live Folder + File preview at the top.
- **Key details:**
  - Overrides `attachBaseContext` using the project's existing `LocaleHelper` wrapper.
  - Calls `EdgeToEdge.enable(this)` before `setContentView` and applies system bar insets.
  - Selects `R.layout.activity_list_metadata_settings_tv` on TV (`DeviceUtils.isTvDevice(this)`) or `R.layout.activity_list_metadata_settings` on Mobile.
  - Renders live preview rows (sample Folder & sample File) formatted with `ListMetadataFormatter`, immediately updated whenever any toggle changes (including collapsing the subtitle `TextView` when empty).
  - Wires all 5 toggle cards + `SwitchMaterial` (on TV: yellow focus fill with dark text/icons, clear checked/unchecked visual indicator when unfocused, crisp white text/icons when unfocused, respecting `ColorblindPalette`).
  - Uses standard project toolbar (56dp mobile frosted squircle / 72dp TV) with back button.

### `app/src/main/res/layout/activity_list_metadata_settings.xml`
- **What:** Mobile layout with top toolbar, **Live Preview** glass card (sample Folder row + sample File row), **Folder Metadata** section (3 toggle cards), and **File Metadata** section (2 toggle cards) inside a scrollable container with fading vertical scrollbars.

### `app/src/main/res/layout/activity_list_metadata_settings_tv.xml`
- **What:** Android TV layout mirroring the mobile layout, following UFM TV focus & readability standards (72dp toolbar, `selector_tv_item_row`, `tv_button_text_selector`, `duplicateParentState="true"`, yellow focus fill with dark text/icons, visible unfocused checked state, frosted glass unfocused surface with white text/icons, fading vertical scrollbars).

### `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/ListMetadataFormatterTest.kt`
- **What:** Plain-JUnit unit test covering all `2³ = 8` folder toggle combinations, all `2² = 4` file toggle combinations, missing/null values, storage label prefixing, both separators (`" · "` and `" • "`), and empty output verification.

## Files to Modify

### `app/src/main/AndroidManifest.xml`
- **What:** Register `.settings.ListMetadataSettingsActivity` (`android:exported="false"`), matching sibling settings activities.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt`
- **What:** Respect the 5 toggles in folder and file subtitle binding and collapse empty TextViews.
- **Key details:**
  - `bindMetadataOnly` (lines 1180–1205) and folder list binding (lines 1529–1547): share helper using `ListMetadataFormatter.formatFolderSubtitle(...)` (`separator = " · "`). Keep `storageLabels` and `relativePath` always visible. Collapse `txtInfo` to `View.GONE` only when both `relativePath` and formatted metadata are empty.
  - File list binding — thumbnail branch (lines 1601–1606) and normal icon branch (lines 1625–1630): gate `dateText` with `isFileLastModifiedVisible` (keeping `storageLabels` and `relativePath` visible); gate `txtSize` with `isFileSizeVisible` (`View.GONE` when off, skipping `Formatter.formatFileSize`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkFileAdapter.kt`
- **What:** Respect the 5 toggles in network/cloud folder and file list binding and collapse empty `txtDetails`.
- **Key details:**
  - `bindMetadataOnly` (lines 811–825) & folder list binding (lines 1176–1188): use `ListMetadataFormatter.formatFolderSubtitle(...)` (`separator = " · "`). Collapse `txtDetails` when empty.
  - File list binding (lines 1213–1221): use `ListMetadataFormatter.formatFileSubtitle(...)` (`separator = " • "`, preserving existing network file style). Collapse `txtDetails` when empty.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/flatview/FlatViewAdapter.kt`
- **What:** Respect file visibility toggles in `FileViewHolder.bind` (lines 239–241) using `ListMetadataFormatter.formatFileSubtitle(..., separator = " • ")`. Collapse `txtFileInfo` when empty.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/ViewModeManager.kt`
- **What:** Wire the new **Customize List Metadata…** card/row inside `showSelectionDialog(...)` (lines 131–203) to dismiss the dialog and launch `ListMetadataSettingsActivity`.

### `app/src/main/res/layout/dialog_select_view_mode.xml` & `app/src/main/res/layout/dialog_select_view_mode_tv.xml`
- **What:** Add a single **List Item Metadata** navigation card/row below the Grid Large card (Mobile: `bg_reindex_option_card`; TV: `selector_tv_item_row` + `tv_button_text_selector` + `duplicateParentState="true"`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` (line 800)
### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt` (line 603)
### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` (line 853)
### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt` (line 376)
- **What:** Add `private var lastMetadataSnapshot = -1` and check `ListMetadataPreferenceManager.snapshot(...)` in `onResume()`; if changed, update snapshot and call `notifyDataSetChanged()` on the active adapter (works identically in Standalone, Tabbed, and Twin Window with zero Activity casts in Fragments).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`
- **What:** Wire the single `cardListMetadataSettings` entry row in Display Settings to launch `ListMetadataSettingsActivity`.

### `app/src/main/res/layout/activity_settings.xml` & `app/src/main/res/layout/activity_settings_tv.xml`
- **What:** Add a single `cardListMetadataSettings` row near `cardIndexIndicator` / `cardGridIndicators` opening `ListMetadataSettingsActivity`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`
- **What:** Register `ListMetadataPreferenceManager.PREFS_NAME` in `getAvailableBackupItems` (near line 299) and `parseBackupContent` (near line 693).

### `app/src/main/res/values/strings.xml`
- **What:** Add new English string resources for Activity title/subtitle, live preview header & sample labels, Folder/File Metadata section headers, 5 toggle titles & ON/OFF subtitles, View Mode dialog & Settings entry row labels, and `backup_pref_list_metadata`. (No existing English strings modified.)

## Data Model
SharedPreferences file: `"list_metadata_prefs"` (`Context.MODE_PRIVATE`):

| Key | Type | Default | Description |
|-----|------|---------|-------------|
| `folder_show_item_count` | `Boolean` | `true` | Show folder item count (e.g., `4 items`) |
| `folder_show_size` | `Boolean` | `true` | Show indexed folder size (e.g., `222 MB`) |
| `folder_show_last_modified` | `Boolean` | `true` | Show folder last modified date |
| `file_show_size` | `Boolean` | `true` | Show file size |
| `file_show_last_modified` | `Boolean` | `true` | Show file last modified date |

## Dependencies
None — uses only existing AndroidX, Material Components, and Kotlin stdlib APIs.

## Test Plan
- **Automated (Plain JUnit):** Run `./gradlew testDebugUnitTest --tests "*ListMetadataFormatterTest*"` to verify all 8 folder combinations, all 4 file combinations, null/empty values, storage labels, and both separators (`" · "` and `" • "`).
- **Build Verification:** Compile mobile & TV debug flavours to verify zero Kotlin/resource errors across `main`, `foss`, and `tv`.
- **Manual Verification:**
  - Open `ListMetadataSettingsActivity` from both Display Settings and the in-browser View Mode dialog.
  - Verify live Folder and File preview updates instantly as each of the 5 toggles changes (and collapses subtitle lines cleanly when all toggles for an item type are OFF).
  - Return to Standalone, Tabbed, and Twin Window browsers (Local/SAF & Network/Cloud) and Flat View; verify immediate update via `onResume()` and zero stray/double separators.
  - Verify storage labels and search relative paths stay visible regardless of the 5 toggles.
  - Verify Grid views remain untouched.
  - Verify persistence across restart and round-trip via Settings Backup & Restore (older backups default all 5 to ON).
  - Verify Android TV D-pad focus (yellow highlight + dark text/icons), unfocused checked state, and unfocused readability (white text on frosted glass) with and without Colorblind Palette.

## Risks & Mitigations
- **Unnecessary full adapter rebind on every `onResume()`** → Guarded by 5-bit `lastMetadataSnapshot` integer comparison; zero rebinds when preferences didn't change.
- **TV focus/checked ambiguity in `ListMetadataSettingsActivity` and View Mode dialog** → Use `selector_tv_item_row`, `tv_button_text_selector`, `duplicateParentState="true"`, explicit checked indicator, and `ColorblindPalette.focusFillText(context)` icon tinting on focus change.
- **Search / `relativePath` line layout breaks when file date is hidden** → `relativePath` and `storageLabels` remain visible independently of the 5 toggles; `txtInfo` only collapses to `View.GONE` when everything on it is empty.
- **Partial metadata on unindexed folders or unknown SMB sizes** → `ListMetadataFormatter` drops null/blank segments before joining, preventing dangling separators.
- **Older backups missing `list_metadata_prefs`** → All getters default to `true`.
