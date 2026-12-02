# Implementation Plan: Show / Hide File Extensions

## Goals
Implement a global **Show / Hide File Extensions** preference (shown by default) that:
1. Strips file extensions strictly for display in Main file browsers (Local/SAF, Network/Cloud, Search, Category, Flat View), Recycle Bin, and Favorites — while preserving real file names in Rename, Batch Rename, Properties/Details, Search matching, and Extension Filters, and never stripping directories, dotfiles, or extensionless files.
2. Integrates into the existing **Onboarding Wizard** File Name Display step with two clearly identified sections — **File Extensions** on top (two glass option cards: Show Extensions / Hide Extensions) and **File Name Length / Display** below — with real-time live preview updates and Reconfigure Mode support on both Mobile and Android TV.
3. Integrates into the existing **Settings → File Name Display** dialog with the same two sections, live preview, and updated Settings card subtitle on both Mobile and Android TV.
4. Provides a quick toggle inside **Sort & Filter** (`SortFilterSheet`) next to Show Hidden Files and Group by Date supporting both **Global** and **Per-Folder** scope across Standalone, Tabbed, and Twin Window modes (Local/SAF and Network/Cloud), with immediate refresh across all visible panes/tabs.
5. Automatically persists in Settings Backup & Restore via `scrolling_text_prefs` with full backward compatibility.

## Architecture Overview

### 1. Preference Storage & Change Notification (`ScrollingTextPreferenceManager`)
- Store `KEY_SHOW_FILE_EXTENSIONS = "show_file_extensions"` (Boolean, default `true`) inside the existing `scrolling_text_prefs` SharedPreferences file managed by `ScrollingTextPreferenceManager`.
- **Why `scrolling_text_prefs`?**
  - `scrolling_text_prefs` is already registered in `SettingsBackupManager.kt` (lines 288 and 632) for Backup & Restore — zero new backup keys or migration needed, and old backups lacking the key cleanly default to `true`.
  - Co-locates all filename presentation preferences (display mode, marquee options, extension visibility) in one manager.
- Add a lightweight observer mechanism (`registerExtensionVisibilityListener` / `unregisterExtensionVisibilityListener` backed by `CopyOnWriteArraySet<() -> Unit>`, invoked inside `setShowFileExtensions(...)` only when the value actually changes). This enables simultaneous instant refresh of **both panes in Twin Window mode** and any resumed browser fragment without Activity casts or tight coupling.

### 2. Centralized Pure Display-Name Formatter (`FileNameDisplayHelper`)
- Add a pure, Android-framework-free helper method `formatDisplayName(fileName: String, isDirectory: Boolean, showExtensions: Boolean): String` to `FileNameDisplayHelper`:
  - Returns `fileName` unchanged when `showExtensions == true`, `isDirectory == true`, `fileName.isEmpty()`, or `fileName.endsWith('.')`.
  - Checks `COMPOUND_EXTENSIONS` (`.tar.gz`, `.tar.bz2`, `.tar.xz`, `.tar.zst`, `.tar.br`, `.tar.lz4`, `.user.js`) case-insensitively first: if matched and `splitIdx > 0` (so base name is non-empty and not just a leading dot), strips the compound extension.
  - Otherwise finds `lastDot = fileName.lastIndexOf('.')`: if `lastDot > 0` (protecting dotfiles like `.gitignore` where `lastDot == 0`, while allowing `.env.local` where `lastDot == 4` → `.env`), returns `fileName.substring(0, lastDot)` if non-blank, else `fileName`.
  - No `android.util.Log` calls so plain JUnit tests run cleanly.
- Extend `FileNameDisplayHelper.applyFileNameDisplay(...)` with an optional parameter `isDirectory: Boolean = false` (and optional `showExtensionsOverride: Boolean? = null` for live previews in Onboarding/Settings before saving):
  - Resolves `val effectiveShowExt = showExtensionsOverride ?: ScrollingTextPreferenceManager.isShowFileExtensions(context)`
  - Resolves `val displayName = formatDisplayName(fileName, isDirectory, effectiveShowExt)`
  - Applies marquee / middle-truncation / end-truncation / multi-line wrapping to `displayName`.
  - Note: For `truncateMiddle`, `displayName` is passed in; if extensions are hidden, `truncateMiddle` naturally truncates the extension-free base name with no phantom extension.

### 3. UI Surfaces (Mobile + Android TV Pairs)
- **Onboarding Wizard (`OnboardingScrollingTextActivity`)**:
  - Update `activity_onboarding_scrolling_text.xml` and `activity_onboarding_scrolling_text_tv.xml` to split options into two clearly identified sections:
    1. **Section 1: File Extensions** (top, right below Live Preview on Mobile; top of the left scrollable options column on TV) with two glass option cards: **Show Extensions** (`cardOptionExtShow`, default selected on fresh install) and **Hide Extensions** (`cardOptionExtHide`), styled consistently with the existing option cards and check badges.
    2. **Section 2: File Name Length / Display** (below Section 1) with an explicit section header above the 6 existing mode cards and marquee sub-options.
  - Live preview uses `FileNameDisplayHelper.formatDisplayName(sampleText, isDirectory = false, showExtensions = selectedShowExtensions)` so toggling extensions updates the preview in real time alongside whichever wrapping/marquee/truncation mode is active.
  - In Reconfigure Mode, loads `ScrollingTextPreferenceManager.isShowFileExtensions(this)`. On Next/Save (`onSaveCurrentSelection()`), persists via `ScrollingTextPreferenceManager.setShowFileExtensions(this, selectedShowExtensions)`.
- **Settings (`SettingsActivity` — File Name Display Dialog)**:
  - Update `dialog_file_name_display.xml` and `dialog_file_name_display_tv.xml` (ensuring `android:scrollbars="vertical"`, `android:fadeScrollbars="true"`, `android:fillViewport="true"` per `UFMStandard`) to add Section 1 (**File Extensions** with two glass option cards `btnExtShow` / `btnExtHide` and check icons `checkExtShow` / `checkExtHide`) at the top of the `NestedScrollView`, followed by Section 2 (**File Name Length / Display**) header above `btnModeMarquee`.
  - Update `SettingsActivity.showFileNameDisplayDialog()` to bind the two extension cards, update the dialog preview immediately, persist on tap, and call `updateFileNameDisplaySubtitle()`.
  - Update `SettingsActivity.updateFileNameDisplaySubtitle()` to append a concise indicator when extensions are hidden (e.g., `"Marquee (Normal) • Extensions hidden"`).
- **Browser Quick Toggle (`SortFilterSheet` & `SortFilterPreferenceManager`)**:
  - Add a new **File Extensions** ChipGroup (`cgFileExtensions` with `chipExtensionsShow` / `chipExtensionsHide`) right below `cgGroupByDate` in both `sheet_sort_filter.xml` and `sheet_sort_filter_tv.xml` (with `android:focusable="true"` on TV chips).
  - Add `val showExtensions: Boolean? = null` to `SortFilterPreferenceManager.SortFilterState` and `SUFFIX_SHOW_EXTENSIONS = "_show_extensions"` to `ufm_folder_sort_prefs` (nullable so existing per-folder overrides saved prior to this feature fall back to the global `ScrollingTextPreferenceManager.isShowFileExtensions(context)`).
  - Add `var currentShowExtensions: Boolean = true` to `SortFilterSheet` and add `showExtensions: Boolean` to the `onApply` callback (mirroring `showHidden`).
  - When `scope == Scope.GLOBAL`: clears `folderSpecificShowExtensions = null` and persists globally via `ScrollingTextPreferenceManager.setShowFileExtensions(context, showExtensions)` (notifying all listeners so open tabs & Twin Window opposite pane refresh).
  - When `scope == Scope.FOLDER`: sets `folderSpecificShowExtensions = showExtensions` and persists `showExtensions = showExtensions` inside `SortFilterState` for that folder via `SortFilterPreferenceManager.saveFolderSpecific(...)`.
  - When navigating between folders (or resetting folder overrides), `folderSpecificShowExtensions` is loaded from `activeState?.showExtensions` (or cleared to `null`) and forwarded to `fileAdapter.showExtensionsOverride`, which passes it to `FileNameDisplayHelper.applyFileNameDisplay(..., showExtensionsOverride = showExtensionsOverride)`.

### 4. Browser & Secondary Screen Adapters
- **Main Local/SAF Browser (`FileAdapter.kt`)**: Pass `isDirectory = file.isDirectory` to `FileNameDisplayHelper.applyFileNameDisplay(...)` at line 1853.
- **Main Network/Cloud Browser (`NetworkFileAdapter.kt`)**: Pass `isDirectory = file.isDirectory` to `FileNameDisplayHelper.applyFileNameDisplay(...)` at line 1356.
- **SAF Picker (`SafPickerActivity.kt`)**: Pass `isDirectory = file.isDirectory` to `FileNameDisplayHelper.applyFileNameDisplay(...)` at line 710.
- **Flat View (`FlatViewAdapter.kt`)**: Format `file.filename` via `FileNameDisplayHelper.formatDisplayName(file.filename, isDirectory = false, showExtensions = ScrollingTextPreferenceManager.isShowFileExtensions(context))` at line 233.
- **Recycle Bin (`RecycleBinAdapter.kt`)**: Format `entity.fileName` via `FileNameDisplayHelper.formatDisplayName(entity.fileName, isDirectory = entity.isDirectory, showExtensions = ScrollingTextPreferenceManager.isShowFileExtensions(context))` at line 121.
- **Favorites (`ManageFavoritesAdapter.kt`)**: Format `item.label` via `FileNameDisplayHelper.formatDisplayName(item.label, isDirectory = item.isFolder, showExtensions = ScrollingTextPreferenceManager.isShowFileExtensions(ctx))` at line 51.
- **Refresh Wiring**:
  - Register `ScrollingTextPreferenceManager.registerExtensionVisibilityListener(...)` in `onStart()` and unregister in `onStop()` in `FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, and `NetworkBrowserFragment` to call `fileAdapter.notifyDataSetChanged()` on the main thread when the preference changes (covers Twin Window opposite pane + SortFilterSheet apply + returning from Settings).
  - In `FlatViewActivity`, `RecycleBinActivity`, and `ManageFavoritesActivity`, ensure `onResume()` refreshes the adapter if the preference changed while away in Settings.

## Files to Create
### `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/FileNameDisplayHelperTest.kt` — Unit tests for extension stripping logic
- **What:** Plain JUnit 4 unit test suite covering `FileNameDisplayHelper.formatDisplayName(...)`.
- **Key details:** Verifies:
  - `showExtensions = true` returns all names unchanged.
  - `isDirectory = true` never strips dots (`Backup.2026`, `com.example.app`, `archive.tar.gz`).
  - Standard files (`report.docx` → `report`, `photo.JPG` → `photo`).
  - Compound extensions (`.tar.gz`, `.tar.bz2`, `.tar.xz`, `.tar.zst`, `.tar.br`, `.tar.lz4`, `.user.js`, case-insensitive `.TAR.GZ`).
  - Non-compound multi-dot files (`ProjectReport.v2.Final.docx` → `ProjectReport.v2.Final`).
  - Dotfiles without extension (`.gitignore` → `.gitignore`, `.nomedia` → `.nomedia`).
  - Hidden files with extension (`.env.local` → `.env`, `.config.json` → `.config`).
  - Extensionless files (`README`, `Makefile` → unchanged).
  - Trailing-dot files (`notes.` → `notes.`).
  - Edge cases: empty string `""`, single dot `"."`, `".."` , `".tar.gz"` (compound extension with empty base name → unchanged, never empty).

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ScrollingTextPreferenceManager.kt` — Extension visibility preference & observer
- **What:** Add `KEY_SHOW_FILE_EXTENSIONS = "show_file_extensions"`, getter/setter, and lightweight listener registry.
- **Key details:**
  - `fun isShowFileExtensions(context: Context): Boolean` (default `true`).
  - `fun setShowFileExtensions(context: Context, show: Boolean)` — writes to `scrolling_text_prefs` and notifies listeners if value changed.
  - `fun registerExtensionVisibilityListener(listener: () -> Unit)` / `fun unregisterExtensionVisibilityListener(listener: () -> Unit)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FileNameDisplayHelper.kt` — Extension-aware display formatting
- **What:** Add `formatDisplayName(...)` and integrate it into `applyFileNameDisplay(...)`.
- **Key details:**
  - `fun formatDisplayName(fileName: String, isDirectory: Boolean = false, showExtensions: Boolean = true): String`.
  - Add `isDirectory: Boolean = false` and `showExtensionsOverride: Boolean? = null` to `applyFileNameDisplay(...)`.
  - Uses `displayName` everywhere inside `applyFileNameDisplay(...)` (TV, Grid, Mobile List, Marquee, Truncate Middle, Truncate End, Multi-line, and `attachTouchScrubbing`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingScrollingTextActivity.kt` — Two-section Onboarding step
- **What:** Add File Extensions selection state (`selectedShowExtensions: Boolean = true`), bind `cardOptionExtShow` / `cardOptionExtHide` + check badges, handle TV focus, update live preview with `formatDisplayName`, and persist in `onSaveCurrentSelection()`.
- **Key details:**
  - Loads saved value in `isReconfigureMode`; defaults to `true` on fresh installs.
  - TV initial focus starts on the selected extension card (or preserves clean vertical D-pad traversal from File Extensions section → File Name Length section).

### `app/src/main/res/layout/activity_onboarding_scrolling_text.xml` — Mobile Onboarding layout
- **What:** Add two section headers (**File Extensions** and **File Name Length**) and the two glass option cards (`cardOptionExtShow`, `cardOptionExtHide`) directly below the Live Preview card and above the existing 6 mode cards.
- **Key details:** Follows existing card radius (`16dp`), glass background (`@color/mobile_glass_card`), stroke, icon container (`@drawable/bg_btn_icon_frosted`), and check badge styling. Enable `android:scrollbars="vertical"` and `android:fadeScrollbars="true"` on the `NestedScrollView`.

### `app/src/main/res/layout/activity_onboarding_scrolling_text_tv.xml` — Android TV Onboarding layout
- **What:** Add **File Extensions** section header + `cardOptionExtShow` / `cardOptionExtHide` at the top of the left scrollable column, followed by the **File Name Length** section header above `cardOptionMarquee`.
- **Key details:** Matches TV glass card style (`@color/tv_glass_white_10`, `14dp` radius, `focusable="true"`, `clickable="true"`, `tv_accent` stroke on selection).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt` — Settings File Name Display dialog & subtitle
- **What:** Update `showFileNameDisplayDialog()` (lines 2798–2960) and `updateFileNameDisplaySubtitle()` (lines 2777–2796).
- **Key details:**
  - Bind `btnExtShow` / `btnExtHide` and `checkExtShow` / `checkExtHide` inside `showFileNameDisplayDialog()`.
  - Update preview text via `FileNameDisplayHelper.formatDisplayName(sampleText, isDirectory = false, showExtensions = currentShowExt)`.
  - Save immediately via `ScrollingTextPreferenceManager.setShowFileExtensions(this, show)` and refresh subtitle.
  - When extensions are hidden, `updateFileNameDisplaySubtitle()` appends `" • " + getString(R.string.settings_file_extensions_hidden_short)`.

### `app/src/main/res/layout/dialog_file_name_display.xml` — Mobile Settings dialog layout
- **What:** Add **File Extensions** section header + two glass option cards (`btnExtShow`, `btnExtHide` with `checkExtShow`, `checkExtHide`) at the top of the `NestedScrollView`, and a **File Name Length** section header above `btnModeMarquee`.
- **Key details:** Set `android:scrollbars="vertical"`, `android:fadeScrollbars="true"`, `android:fillViewport="true"` on the `NestedScrollView` per `UFMStandard`.

### `app/src/main/res/layout/dialog_file_name_display_tv.xml` — Android TV Settings dialog layout
- **What:** Mirror the two-section layout in TV glass `MaterialCardView` style (`btnExtShow`, `btnExtHide` with `focusable="true"`, `clickable="true"`), plus `android:fadeScrollbars="true"` and `android:fillViewport="true"` on the `NestedScrollView`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/SortFilterPreferenceManager.kt` — Per-folder extension override persistence
- **What:** Persist nullable `showExtensions: Boolean? = null` in `SortFilterState` and encrypted per-folder prefs (`SUFFIX_SHOW_EXTENSIONS = "_show_extensions"`).
- **Key details:**
  - Read `all[key + SUFFIX_SHOW_EXTENSIONS] as? Boolean` in `ensureLoaded()` (null when absent, preserving backward compatibility for existing folder overrides).
  - Write `SUFFIX_SHOW_EXTENSIONS` in `saveFolderSpecific()` when non-null (or remove when null), and remove `key + SUFFIX_SHOW_EXTENSIONS` in `clearFolderSpecific()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/SortFilterSheet.kt` — Global & Per-Folder quick toggle in Sort & Filter
- **What:** Add `currentShowExtensions: Boolean = true`, bind `cgFileExtensions` (`chipExtensionsShow`, `chipExtensionsHide`), wire into Reset button (resets to Show), and pass `showExtensions: Boolean` in `onApply` (mirroring `showHidden`).
- **Key details:** All 4 browser callers (`FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, `NetworkBrowserFragment`) initialize `sheet.currentShowExtensions` from `activeState?.showExtensions ?: ScrollingTextPreferenceManager.isShowFileExtensions(ctx)` and handle `Scope.GLOBAL` vs `Scope.FOLDER` in `sheet.onApply` identically to `showHidden`.

### `app/src/main/res/layout/sheet_sort_filter.xml` & `app/src/main/res/layout/sheet_sort_filter_tv.xml` — Sort & Filter layouts
- **What:** Add the **File Extensions** label and `cgFileExtensions` (`chipExtensionsShow` / `chipExtensionsHide`) right below `cgGroupByDate` in both Mobile and TV layouts.
- **Key details:** Matches `cgHiddenFiles` / `cgGroupByDate` chip styling (`@style/Widget.Material3.Chip.Filter`, `singleSelection="true"`, `selectionRequired="true"`, `focusable="true"` on TV).

### Browser Adapters & Lifecycle Refresh
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt` — Add `var showExtensionsOverride: Boolean? = null` and pass `isDirectory = file.isDirectory, showExtensionsOverride = showExtensionsOverride` to `FileNameDisplayHelper.applyFileNameDisplay(...)` (line 1853).
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkFileAdapter.kt` — Add `var showExtensionsOverride: Boolean? = null` and pass `isDirectory = file.isDirectory, showExtensionsOverride = showExtensionsOverride` to `FileNameDisplayHelper.applyFileNameDisplay(...)` (line 1356).
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/SafPickerActivity.kt` — Pass `isDirectory = file.isDirectory` to `FileNameDisplayHelper.applyFileNameDisplay(...)` (line 710).
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` — Add `folderSpecificShowExtensions: Boolean? = null`, sync from `SortFilterPreferenceManager.loadForPath(...)` on directory load, wire `SortFilterSheet` (`Scope.GLOBAL` vs `Scope.FOLDER`), update `fileAdapter.showExtensionsOverride`, and register/unregister global extension visibility listener in `onStart()`/`onStop()`.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt` — Same per-folder + global wiring (zero Activity casts; updates Twin Window panes immediately).
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` — Same per-folder + global wiring for Network/Cloud shares.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt` — Same per-folder + global wiring for Network/Cloud tabs & Twin Window panes.

### Secondary Views (Confirmed in Scope)
- `app/src/main/java/za/kilowatch/ultimatefilemanager/flatview/FlatViewAdapter.kt` — Apply `FileNameDisplayHelper.formatDisplayName(...)` at line 233.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/flatview/FlatViewActivity.kt` — Ensure `onResume()` refreshes adapter if extension visibility changed.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinAdapter.kt` — Apply `FileNameDisplayHelper.formatDisplayName(...)` with `isDirectory = entity.isDirectory` at line 121.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinActivity.kt` — Ensure `onResume()` refreshes adapter if extension visibility changed.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ManageFavoritesAdapter.kt` — Apply `FileNameDisplayHelper.formatDisplayName(...)` with `isDirectory = item.isFolder` at line 51.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ManageFavoritesActivity.kt` — Ensure `onResume()` refreshes adapter if extension visibility changed.

### `app/src/main/res/values/strings.xml` — Localized strings
- **What:** Add new English string resources (no existing English strings modified, so no stale translation deletions needed):
  - `onboarding_file_extensions_section` — `"File Extensions"`
  - `onboarding_file_name_length_section` — `"File Name Length"`
  - `settings_file_extensions_show` — `"Show Extensions"`
  - `settings_file_extensions_show_desc` — `"Display full file names with extensions (e.g. report.pdf)"`
  - `settings_file_extensions_hide` — `"Hide Extensions"`
  - `settings_file_extensions_hide_desc` — `"Hide trailing extensions in file lists for a cleaner view (e.g. report)"`
  - `settings_file_extensions_hidden_short` — `"Extensions hidden"`
  - `sort_file_extensions_label` — `"File Extensions"`
  - `sort_file_extensions_show` — `"Show"`
  - `sort_file_extensions_hide` — `"Hide"`
- **Post-addition:** Run `python -u translate_strings.py verify` as the final implementation task.

## Data Model
- **SharedPreferences files:**
  - `scrolling_text_prefs` (already registered in `SettingsBackupManager.kt`) — new global key `show_file_extensions` (`Boolean`, default `true`).
  - `ufm_folder_sort_prefs` (encrypted per-folder sort prefs managed by `SortFilterPreferenceManager`) — new optional per-folder suffix `_show_extensions` (`Boolean`, omitted/null when inheriting global).
- No Room database schema changes. No new SharedPreferences files. No new `ic_*.xml` drawables (reuses existing `@drawable/ic_file` / `@drawable/ic_eye_preview` / `@drawable/ic_check_circle` drawables).

## Dependencies
- No new third-party dependencies.

## Test Plan
1. **Unit Tests (`./gradlew testMobileGoogleDebugUnitTest`)**:
   - Run `FileNameDisplayHelperTest` covering all 10+ edge cases (standard files, compound extensions, multi-dot files, dotfiles, hidden files with extensions, directories with dots, extensionless files, trailing-dot files, empty/dot-only protection).
2. **Build Verification (`./gradlew assembleMobileGoogleDebug` & `assembleTvGoogleDebug`)**:
   - Verify Mobile and TV variants compile cleanly with zero resource or Kotlin errors.
3. **Translation Verification (`python -u translate_strings.py verify`)**:
   - Verify all new string keys are synchronized across all locale `strings.xml` files.
4. **Functional / Device Verification (in `/verify` & `/test`)**:
   - **FR-01 / FR-05:** Fresh onboarding shows "Show Extensions" selected by default; toggling "Hide Extensions" removes `.docx` from the live preview immediately on both Mobile & TV; Reconfigure Mode preserves the saved choice.
   - **FR-06:** Settings → File Name Display dialog shows both sections, updates preview live, updates Settings card subtitle when hidden.
   - **FR-07 / FR-08:** Toggling File Extensions in `SortFilterSheet` immediately refreshes Standalone, Tabbed, and both panes of Twin Window (Local/SAF & Network/Cloud).
   - **FR-02 / FR-03 / FR-04:** Verify folders with dots, `.gitignore`, `archive.tar.gz`, `Project.v2.docx`, Recycle Bin, Flat View, Favorites, and confirm Rename / Properties / Search still see the real extension.
   - **FR-09:** Export Settings Backup, toggle preference, restore backup, verify preference is restored.

## Risks & Mitigations
- **Risk:** `FileAdapter` or `NetworkFileAdapter` might set `txtName.text = file.name` in an alternate code path (e.g. partial payload bind or header/grid view) bypassing `FileNameDisplayHelper.applyFileNameDisplay`.
  → **Mitigation:** Audit every `txtName.text =` / `txtFileName.text =` assignment in `FileAdapter.kt` and `NetworkFileAdapter.kt` during implementation to ensure all file item binds go through `FileNameDisplayHelper`.
- **Risk:** `ScrollingTextHelper.attachTouchScrubbing(textView, fileName)` receives the raw `fileName` if not updated, revealing the hidden extension when the user scrubs a long name.
  → **Mitigation:** Inside `FileNameDisplayHelper.applyFileNameDisplay`, pass `displayName` (not raw `fileName`) to `attachTouchScrubbing`.
- **Risk:** Listener leak if a browser activity/fragment forgets to unregister from `ScrollingTextPreferenceManager`.
  → **Mitigation:** Always pair `registerExtensionVisibilityListener` in `onStart()` with `unregisterExtensionVisibilityListener` in `onStop()` and guard adapter updates with `::fileAdapter.isInitialized` and `isAdded` (for Fragments).
- **Risk:** TV D-pad focus could feel cramped in `OnboardingScrollingTextActivity` or `dialog_file_name_display_tv` after adding the File Extensions section on top.
  → **Mitigation:** Both layouts already wrap the options in a vertical `ScrollView` / `NestedScrollView`; verify `nextFocus` / vertical traversal and initial focus cleanly land on the top section.
