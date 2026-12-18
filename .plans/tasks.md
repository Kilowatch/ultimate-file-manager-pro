# Task List: Granular List Item Metadata Visibility Options (Issue #88)

## Setup
- [x] [T001] Update FR-06 and Success Criteria in `.plans/spec.md` to reflect the dedicated `ListMetadataSettingsActivity` with live Folder + File preview opened from both Display Settings and the View Mode dialog (per `.plans/clarifications.md` Q1).
- [x] [T002] [P] Add new English string resources in `app/src/main/res/values/strings.xml` — Activity title/subtitle, live preview card header & sample folder/file labels, Folder Metadata & File Metadata section headers, 5 toggle titles and ON/OFF subtitles, View Mode dialog & Settings entry labels, and `backup_pref_list_metadata` (do NOT modify existing English strings).

## Foundation
- [x] [T003] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ListMetadataPreferenceManager.kt` — SharedPreferences `"list_metadata_prefs"` with 5 boolean keys defaulting to `true`, getters/setters, and 5-bit `snapshot(context): Int` helper.
- [x] [T004] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ListMetadataFormatter.kt` — pure Kotlin helper (zero Android imports / zero `Log`) providing `formatFolderSubtitle(...)` and `formatFileSubtitle(...)` with configurable separator (`" · "` default, `" • "` supported) and dropping null/blank/disabled segments.
- [x] [T005] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/ListMetadataFormatterTest.kt` — plain-JUnit tests covering all 8 folder toggle combinations, all 4 file toggle combinations, null/blank values, storage labels, and both separators (`" · "` and `" • "`).
- [x] [T006] Register `ListMetadataPreferenceManager.PREFS_NAME` in `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` (`getAvailableBackupItems()` near line 299 and `parseBackupContent()` near line 693).

## Feature Implementation
- [x] [T007] [P] Create mobile layout `app/src/main/res/layout/activity_list_metadata_settings.xml` — 56dp toolbar, top **Live Preview** glass card (sample Folder row + sample File row), **Folder Metadata** section (3 toggle cards), and **File Metadata** section (2 toggle cards) inside a scrollable container with fading vertical scrollbars.
- [x] [T008] [P] Create TV layout `app/src/main/res/layout/activity_list_metadata_settings_tv.xml` — 72dp toolbar, top **Live Preview** card, and grouped Folder/File toggle rows meeting UFM Android TV standards (`selector_tv_item_row`, `tv_button_text_selector`, `duplicateParentState="true"`, yellow focus fill with dark text/icons, visible unfocused checked state, frosted glass unfocused surface with white text/icons, fading vertical scrollbars).
- [x] [T009] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ListMetadataSettingsActivity.kt` — single Activity class with `attachBaseContext` locale wrapper, `EdgeToEdge.enable(this)` + inset handling, dual layout selection (`DeviceUtils.isTvDevice`), instant live Folder + File preview updates via `ListMetadataFormatter`, and TV focus/Colorblind Palette icon tinting.
- [x] [T010] Register `.settings.ListMetadataSettingsActivity` (`android:exported="false"`) in `app/src/main/AndroidManifest.xml`.
- [x] [T011] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt` — apply `ListMetadataPreferenceManager` + `ListMetadataFormatter` in `bindMetadataOnly` (line 1180), folder list binding (line 1529), and both file list branches (lines 1601–1606 & 1625–1630). Preserve `storageLabels` and `relativePath`, skip `Formatter.formatFileSize` when hidden, and collapse `txtInfo` / `txtSize` to `View.GONE` when empty.
- [x] [T012] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkFileAdapter.kt` — apply `ListMetadataPreferenceManager` + `ListMetadataFormatter` in `bindMetadataOnly` (line 811), folder list binding (line 1176, `" · "`), and file list binding (line 1213, `" • "`). Collapse `txtDetails` to `View.GONE` when empty.
- [x] [T013] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/flatview/FlatViewAdapter.kt` — apply `ListMetadataPreferenceManager` + `ListMetadataFormatter` in `FileViewHolder.bind` (lines 239–241, `" • "`). Collapse `txtFileInfo` to `View.GONE` when empty.
- [x] [T014] Add `cardListMetadataSettings` entry row in `app/src/main/res/layout/dialog_select_view_mode.xml` and `app/src/main/res/layout/dialog_select_view_mode_tv.xml` below the Grid Large card, and wire it in `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/ViewModeManager.kt` (`showSelectionDialog`) to dismiss the dialog and launch `ListMetadataSettingsActivity`.
- [x] [T015] Add `cardListMetadataSettings` entry row in `app/src/main/res/layout/activity_settings.xml` and `app/src/main/res/layout/activity_settings_tv.xml` near `cardIndexIndicator` / `cardGridIndicators`, and wire it in `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt` to launch `ListMetadataSettingsActivity`.
- [x] [T016] Add `lastMetadataSnapshot` check in `onResume()` across all 4 browsers so returning from `ListMetadataSettingsActivity` refreshes immediately without unnecessary rebinds:
  - `FileBrowserActivity.kt` (line 800)
  - `FileBrowserFragment.kt` (line 603)
  - `NetworkBrowserActivity.kt` (line 853)
  - `NetworkBrowserFragment.kt` (line 376)

## Polish & Testing
- [x] [T017] Run `ListMetadataFormatterTest` via `./gradlew testMobileGoogleDebugUnitTest --tests "*ListMetadataFormatterTest*"` (and verify tests pass for all 8 folder + 4 file combinations).
- [x] [T018] Verify compilation individually (one variant per command):
  - `./gradlew assembleMobileGoogleDebug` *(PASS)*
  - `./gradlew assembleTvGoogleDebug` *(PASS)*
  - `./gradlew assembleMobileFossDebug` *(skipped per user request)*
- [x] [T019] Confirm no conflicting overrides in `app/src/foss/res/` or `app/src/tv/res/` for any modified layout/resource.
- [x] [T020] Update `CHANGELOG.md` under the current top version header (`### Added` — no version bump).
- [ ] [T021] Run `python -u translate_strings.py verify` to sync translations *(user will run manually)*
