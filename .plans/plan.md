# Implementation Plan: Tools Hub & Tool Suite Fixes

## Goals
Deliver all five requirements and success criteria defined in `.plans/spec.md`:
1. Move the **Tools** tile from **Storage** to **Utilities** on the Main Menu (Mobile & Android TV), including full custom-tile, edge-menu, and picker-suppression support.
2. Replace every Android system SAF/media picker across all Tools Hub tools (11 `tools/` activities + 3 `viewer/` tools launched from Tools Hub) with UFM's internal file picker supporting single-file and multi-file selection across local, SAF, network, and online/cloud storage.
3. Fix Android TV D-pad focus navigation in `ToolsHubActivity` so moving Up from the tools grid reliably refocuses the active category button ("All", "PDF Tools", etc.) and Search bar.
4. Add an inline **Save Location** selector (defaulting to the last-remembered folder or source file's folder) backed by UFM's internal folder picker (local, SAF, network, and online/cloud shares) to all 10 file-producing `tools/` activities.
5. Bring "Add Files", "Select File", and all primary/secondary/toggle controls across all 24 Mobile & TV tool layouts into full compliance with `UFMStandard` and the 3-state Android TV Focus & Readability Standard.

---

## Architecture Overview

```mermaid
flowchart TD
    MainMenu["StorageBrowserActivity (Main Menu)<br/>Tools tile under Utilities; hidden in picker modes"] --> ToolsHub["ToolsHubActivity (Mobile + TV)<br/>TV DPAD_UP escape → active category btn"]
    ToolsHub --> ToolAct["Tool Activity (11 tools/ + 3 viewer/)<br/>Inline Save Location card + UFMStandard buttons"]
    ToolAct -->|"Pick Input (Single or Multi)"| FilePicker["StorageBrowserActivity<br/>EXTRA_PICKER_MODE + EXTRA_PICKER_MULTI_SELECT<br/>+ EXTRA_PICKER_EXTENSIONS"]
    FilePicker --> LocalFile["FileBrowserActivity<br/>Local / SAF files"]
    FilePicker --> NetFile["NetworkBrowserActivity<br/>SMB/NFS/FTP/SFTP/WebDAV/Cloud/TV<br/>Downloads to cache/unified_picker"]
    ToolAct -->|"Change Save Location"| FolderPicker["StorageBrowserActivity<br/>EXTRA_TOOL_DEST_PICKER"]
    FolderPicker --> LocalDir["FileBrowserActivity<br/>FAB 'Use This Folder'"]
    FolderPicker --> NetDir["NetworkBrowserActivity<br/>FAB 'Use This Folder'"]
    ToolAct -->|"Publish Outputs"| Staging["ToolFileStagingHelper.publishOutputFiles()<br/>Local / SAF / Network / Cloud + SMB server-mode strip"]
```

### Key Architectural Decisions
1. **Extend existing `EXTRA_PICKER_MODE` rather than building a parallel picker:** UFM's `StorageBrowserActivity` → `CustomTileActivity` → `FileBrowserActivity` / `NetworkBrowserActivity` pipeline already supports single-file picking with extension filtering and remote file staging (`NetworkBrowserActivity.downloadAndReturnFile`). Adding `EXTRA_PICKER_MULTI_SELECT` and `EXTRA_PICKER_MAX_COUNT` reuses all existing storage volume discovery, picker suppression (`showFeatureTiles`), rclone initialization, and TV/Mobile UI.
2. **Follow `folder_picker_standard.md` for `EXTRA_TOOL_DEST_PICKER`:** Adds a dedicated picker extra propagated through `StorageBrowserActivity` and `CustomTileActivity` to `FileBrowserActivity` (returns `RESULT_SELECTED_LOCAL_PATH`) and `NetworkBrowserActivity` (returns `RESULT_SELECTED_SHARE_ID` + `RESULT_SELECTED_NET_PATH`).
3. **Centralize output destination modeling and remote publishing:** Introduce a pure-Kotlin `ToolOutputDestination` model (no `android.util.Log` so plain-JUnit tests work), persist the last-chosen destination in `ToolPreferencesManager` (`tools_hub_prefs`, already registered in `SettingsBackupManager.kt:346,782`), and publish outputs via `ToolFileStagingHelper.publishOutputFiles(...)` supporting Local, SAF, Network (`NetworkShareRepository`), Paired TV (`PairingManager`), and Online/rclone (`OnlineStorageRepository`), including SMB server-mode share prefix stripping.
4. **Reusable Save Location include layout:** Create paired `include_tool_save_location.xml` (Mobile) and `include_tool_save_location_tv.xml` (TV) layouts plus a small `ToolSaveLocationController` helper so all 10 file-producing tool activities share identical UFMStandard UI, path display, fallback logic, and folder-picker wiring without duplicating boilerplate.
5. **TV Focus Escape mirrors `MediaItemAdapter` / `MediaGalleryActivity`:** Combine declarative `nextFocusUp` / `nextFocusDown` and non-focusable `HorizontalScrollView` in XML with an explicit `onTopRowFocusUp` key handler in `ToolsHubAdapter` for the first row of tool cards under the non-focusable full-span `SectionHeader`.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolOutputDestination.kt`
- **What:** Pure-Kotlin value model representing a tool's output destination (`Local(dirPath)` or `Network(shareId, remotePath, displayLabel)`) plus JSON serialization/deserialization helpers for `ToolPreferencesManager` and pure path-formatting utilities.
- **Key details:** No `android.util.Log` or Android framework dependencies so it is directly unit-testable under plain JUnit.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolPickerHelper.kt`
- **What:** Centralized intent builder and result extractor for all Tools Hub internal file pickers (single & multi-file) and save-location folder pickers.
- **Key details:**
  - `buildFilePickerIntent(context, extensions: Set<String>, multiSelect: Boolean, maxCount: Int = 0): Intent`
  - `extractPickedPaths(data: Intent?): List<String>`
  - `buildFolderPickerIntent(context): Intent`
  - `extractOutputDestination(context, data: Intent?): ToolOutputDestination?` (resolves share display name across `NetworkShareRepository`, `PairingManager`, and `OnlineStorageRepository`).

### `app/src/main/res/layout/include_tool_save_location.xml` & `app/src/main/res/layout/include_tool_save_location_tv.xml`
- **What:** Reusable inline Save Location card included in all 10 file-producing tool activities (Mobile & TV).
- **Key details:**
  - Contains `txtSaveLocation` (ellipsized middle path label) and `btnChangeSaveLocation` (`OutlinedButton` with `12dp` corner radius on Mobile; 3-state `selector_tv_button` with `sans-serif-bold` and `tv_button_text_selector` on TV).

### `app/src/test/java/za/kilowatch/ultimatefilemanager/tools/ToolOutputDestinationTest.kt`
- **What:** Plain-JUnit unit tests verifying `ToolOutputDestination` serialization round-trips, SMB server-mode path splitting, and collision-safe naming helpers.

---

## Files to Modify

### Area 1 — Main Menu Placement (`tools_tile` → Utilities)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAdapter.kt`**
  - Lines 162–164 (`defaultCategoryForTile`): add `item.isToolsTile` to `MainMenuViewModeManager.CATEGORY_UTILITIES`.
  - Lines 135–144 (`isFeatureTile`): add `item.isToolsTile`.
  - Lines 1648–1653 (`bind` → `isSpecialTile`): add `item.isToolsTile`.
  - Lines 1903–1926 (`formatTileSubtitle`): add `item.isToolsTile` to `isSpecialTile` and return `item.subtitle ?: context.getString(R.string.tile_tools_hub_subtitle)`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`**
  - Lines 3032–3048 (`filterForTileIconPicker`): add `!item.isToolsTile`.
  - Lines 2878–2888 (`showColorPickerForTile` → `resolvedSubtitle`): add `item.isToolsTile -> getString(R.string.tile_tools_hub_subtitle)`.
  - Lines 5637–5699 (`loadStorageVolumes`): place `tools_tile` inside its own `if (showFeatureTiles)` block alongside `notepad_tile`, `scanner_tile`, and `downloads_manager_tile` for consistent Utilities grouping on TV as well.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/CustomTileActivity.kt`**
  - Lines 474–490 (`navigateTile`): add `item.isToolsTile -> startActivity(Intent(this, ToolsHubActivity::class.java))`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageTileActionHandler.kt`**
  - Lines 32–44 (`launchTile`): add `item.isToolsTile -> activity.startActivity(Intent(activity, ToolsHubActivity::class.java))`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/EdgeMenuAdapter.kt`**
  - Lines 70–75 (`onBindViewHolder`): add `item.isToolsTile -> context.getString(R.string.tile_tools_hub_subtitle)`.

### Area 2 & 4 — Internal UFM File Picker (Multi-Select) & Folder Picker (`EXTRA_TOOL_DEST_PICKER`)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`**
  - Companion constants (around L460–510): add `EXTRA_PICKER_MULTI_SELECT`, `EXTRA_PICKER_MAX_COUNT`, `RESULT_SELECTED_PATHS`, and `EXTRA_TOOL_DEST_PICKER`.
  - `onCreate` (around L725): parse `isPickerMultiSelect`, `pickerMaxCount`, and `isToolDestPicker`.
  - Multi-select picker mode: when `isPickerMode && isPickerMultiSelect`, file taps toggle selection (enforcing `pickerMaxCount` with a toast if reached), folders navigate normally, and `fabPaste` displays `"Select Files (N)"` (`R.string.tool_picker_confirm_files`) to return `RESULT_SELECTED_PATHS` (`ArrayList<String>`).
  - Folder picker mode: add `isToolDestPicker` branch in `onResume()` FAB setup (`fabPaste` = `"Use This Folder"`) and `showConfirmToolDestPickerDialog()` returning `RESULT_SELECTED_LOCAL_PATH` + `RESULT_SELECTED_PATH`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt`**
  - Parse `EXTRA_PICKER_MULTI_SELECT`, `EXTRA_PICKER_MAX_COUNT`, and `EXTRA_TOOL_DEST_PICKER` (around L678).
  - Multi-select picker mode: allow toggling file selection while browsing folders, show `fabPaste` `"Select Files (N)"`, and implement `downloadAndReturnFiles(selectedFiles)` (staging all selected remote files into `File(cacheDir, "unified_picker")` with a cancellable progress dialog and returning `RESULT_SELECTED_PATHS`).
  - Folder picker mode: add `isToolDestPicker` branch in `onResume()` FAB setup and `showConfirmToolDestPickerDialog()` returning `RESULT_SELECTED_SHARE_ID` + `RESULT_SELECTED_NET_PATH`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`**
  - Parse `isPickerMultiSelect`, `pickerMaxCount`, `isToolDestPicker` in `onCreate()` (around L1424).
  - Capture `capturedIsToolDestPicker` in `loadStorageVolumes()` and add `!capturedIsToolDestPicker` to `showFeatureTiles` (around L5606) and to picker mode checks (around L5851).
  - Propagate `EXTRA_PICKER_MULTI_SELECT`, `EXTRA_PICKER_MAX_COUNT`, and `EXTRA_TOOL_DEST_PICKER` across custom tiles (`onStorageTileClicked` L3066), SAF locations (L3140), local volumes (L4047), network shares (L3390), and online storage (L3612).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/CustomTileActivity.kt`**
  - Read `isPickerMultiSelect`, `pickerMaxCount`, `isToolDestPicker` in `onCreate()` (L144–160) and propagate them in `Intent.applyPickerExtras()` (L715–740) and picker-mode check.

### Area 3 — Android TV Focus Navigation in Tools Hub
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/hub/ToolsHubAdapter.kt`**
  - Add `spanCount: Int = 3` and `onTopRowFocusUp: (() -> Boolean)? = null`.
  - Add `isInFirstToolRow(adapterPos: Int): Boolean` (returns `true` for the first row of `ToolCard`s after the initial `SectionHeader`).
  - On TV `ToolVH`, attach `setOnKeyListener` intercepting `ACTION_DOWN` + `KEYCODE_DPAD_UP` when `isInFirstToolRow(bindingAdapterPosition)` and invoking `onTopRowFocusUp`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/hub/ToolsHubActivity.kt`**
  - Keep `tvCategoryButtons: List<Pair<MaterialButton, ToolCategory?>>` as a member field.
  - Pass `onTopRowFocusUp` to `ToolsHubAdapter` that scrolls `recyclerTools` to position `0` and focuses the currently selected category button (defaulting to `btnTvCatAll`), returning `true`.
  - Wire `btnEmptyClearSearch` `DPAD_UP` focus restoration to the active category button when the empty state is shown.
- **`app/src/main/res/layout/activity_tools_hub_tv.xml`**
  - Add `android:id="@+id/scrollTvCategories"`, `android:focusable="false"`, and `android:descendantFocusability="afterDescendants"` to `<HorizontalScrollView>` (L120).
  - Add `android:nextFocusUp="@id/edtSearch"` and `android:focusableInTouchMode="false"` to all 6 category buttons (`btnTvCatAll`..`btnTvCatUtility`), `android:nextFocusDown="@id/btnTvCatAll"` and `android:nextFocusUp="@id/btnBack"` to `edtSearch`, and `android:descendantFocusability="afterDescendants"` + `android:nextFocusUp="@id/btnTvCatAll"` to `recyclerTools` (L237) and `btnEmptyClearSearch` (L266).

### Area 4 — Output Save Location Persistence, Staging & Tool Wiring
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolPreferencesManager.kt`**
  - Add `saveLastOutputDestination(context, dest: ToolOutputDestination)` and `getLastOutputDestination(context): ToolOutputDestination?` in `tools_hub_prefs` (already registered in `SettingsBackupManager.kt`).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolFileStagingHelper.kt`**
  - Add `resolveDefaultDestination(context, firstSourcePath: String?): ToolOutputDestination` (checks remembered destination accessibility across local/SAF/network/online/TV repos, falling back to `defaultOutputDirectory`).
  - Add `publishOutputFiles(context, stagedOutputs: List<File>, destination: ToolOutputDestination, onProgress: ((Int, Int) -> Unit)? = null): PublishResult` supporting:
    - Local directories (free-space check, collision-safe `uniqueFile`, `notifyMediaScanner`).
    - SAF directories (`SafTreeManager.openOutputStream` with collision-safe naming).
    - Network / Online / rclone / Paired TV shares (3-repo resolution, `RCloneShareClient.prepareForBrowse` if rclone, SMB server-mode prefix stripping, read-only DLNA rejection, `TvShareClient.uploadStream` for TV, `TransferConflictHelper.uploadLocalToNetworkAtomic` / `openOutputStream` for all others, temp cleanup).
- **Replace SAF/Media Pickers & Wire Save Location across all Tool Activities:**
  1. `tools/audio/AudioConvertActivity.kt` — replace `GetContent` with `ToolPickerHelper` (single, `VIDEO_EXTENSIONS` or `AUDIO_EXTENSIONS + VIDEO_EXTENSIONS`), wire Save Location + `publishOutputFiles`.
  2. `tools/audio/AudioToolsActivity.kt` — replace `GetContent`/`GetMultipleContents` with `ToolPickerHelper` (single/multi per `toolId`), wire Save Location + `publishOutputFiles`.
  3. `tools/image/BackgroundRemoverActivity.kt` — replace `GetContent` with `ToolPickerHelper` (single, `IMAGE_EXTENSIONS`), wire Save Location + `publishOutputFiles`.
  4. `tools/image/ImageOcrActivity.kt` — replace `GetContent` with `ToolPickerHelper` (single, `IMAGE_EXTENSIONS`), wire Save Location + `publishOutputFiles` for `btnSaveTxt`.
  5. `tools/image/PhotoCollageActivity.kt` — replace `GetMultipleContents` with `ToolPickerHelper` (multi, max 9, `IMAGE_EXTENSIONS`), wire Save Location + `publishOutputFiles`.
  6. `tools/image/PhotoQrScannerActivity.kt` — replace `GetContent` with `ToolPickerHelper` (single, `IMAGE_EXTENSIONS`). *(Read-only; no save location needed.)*
  7. `tools/pdf/PdfEditSignActivity.kt` — replace `GetContent` with `ToolPickerHelper` (single, `PDF_EXTENSIONS`), wire Save Location + `publishOutputFiles`.
  8. `tools/pdf/PdfLockUnlockActivity.kt` — replace `GetContent` with `ToolPickerHelper` (single, `PDF_EXTENSIONS`), wire Save Location + `publishOutputFiles`.
  9. `tools/pdf/PdfMergeSplitActivity.kt` — replace `GetContent`/`GetMultipleContents` with `ToolPickerHelper` (single/multi, `PDF_EXTENSIONS`), wire Save Location + `publishOutputFiles`.
  10. `tools/pdf/PdfPageToolsActivity.kt` — replace `GetContent`/`GetMultipleContents` with `ToolPickerHelper` (single/multi with `WORD_EXTENSIONS` / `MARKDOWN_EXTENSIONS` / `IMAGE_EXTENSIONS` / `PDF_EXTENSIONS` per `toolId`), wire Save Location + `publishOutputFiles`.
  11. `tools/video/VideoToolsActivity.kt` — replace `GetContent`/`GetMultipleContents` with `ToolPickerHelper` (single/multi, `VIDEO_EXTENSIONS`), wire Save Location + `publishOutputFiles`.
  12. `viewer/ImageCompressActivity.kt` — replace `addImagesLauncher` (`GetMultipleContents`, L65–99) with `ToolPickerHelper` (multi, `IMAGE_EXTENSIONS`). *(Already has UFM Save Location selector.)*
  13. `viewer/ExifToolsActivity.kt` — replace `addPhotosLauncher` (`GetMultipleContents`, L66–86) with `ToolPickerHelper` (multi, `IMAGE_EXTENSIONS`). *(Already has UFM Save Location selector.)*
  14. `viewer/GifCreatorActivity.kt` — replace `addGifImagesLauncher` (`GetMultipleContents`, L62–88) with `ToolPickerHelper` (multi, `IMAGE_EXTENSIONS`). *(Already has UFM Save Location selector.)*

### Area 5 — UFMStandard Button Styling, Save Location Includes & TV Readability (All 24 Tool Layouts + Strings)
- **Mobile layouts (12 files):** `activity_tools_hub.xml`, `activity_audio_convert.xml`, `activity_audio_tools.xml`, `activity_background_remover.xml`, `activity_image_ocr.xml`, `activity_pdf_edit_sign.xml`, `activity_pdf_lock_unlock.xml`, `activity_pdf_merge_split.xml`, `activity_pdf_page_tools.xml`, `activity_photo_collage.xml`, `activity_photo_qr_scanner.xml`, `activity_video_tools.xml`:
  - Convert all 18 plain `TextButton` action/picker buttons (`btnPickFile`, `btnPickFiles`, `btnPickPhotos`, `btnSave`, `btnSaveTxt`, `btnOpenUrl`, `btnPrevPage`, `btnNextPage`, `btnClearSig`, `btnCycleLayout`) to `Widget.Material3Expressive.Button.OutlinedButton` with `app:cornerRadius="12dp"`, `app:strokeColor="@color/mobile_glass_stroke"`, `app:strokeWidth="1.5dp"`, `app:backgroundTint="@color/mobile_glass_card"`, `android:textColor="@color/mobile_text_primary"`, `android:fontFamily="sans-serif-bold"`. Add `layout_marginEnd="8dp"` to `btnPickPhotos` in `activity_photo_collage.xml`.
  - Add explicit `android:textColor="@android:color/white"` and `android:fontFamily="sans-serif-bold"` to all 12 primary buttons.
  - Add explicit `android:textColor="@color/mobile_text_secondary"` to all 4 `btnCancelOp` buttons.
  - Add `<include layout="@layout/include_tool_save_location" />` to the 10 file-producing mobile layouts.
- **TV layouts (12 files):** `activity_tools_hub_tv.xml` + 11 tool `_tv.xml` layouts:
  - Add `android:fontFamily="sans-serif-bold"` to all 34 TV `MaterialButton`s currently missing it.
  - Add `android:minWidth="56dp"` and `android:paddingHorizontal="16dp"` to `btnPrevPage` / `btnNextPage` in `activity_pdf_edit_sign_tv.xml`.
  - Restyle `chkMuteAudio` in `activity_video_tools_tv.xml` (L192) as a 3-state focusable TV toggle (`selector_tv_button` + `tv_button_text_selector` + `sans-serif-bold`, or focus-highlighted container) so D-pad focus and checked state are clearly visible and Colorblind Palette compliant.
  - Add `<include layout="@layout/include_tool_save_location_tv" />` to the 10 file-producing TV layouts.
- **`app/src/main/res/values/strings.xml`**:
  - Add new string resources for Save Location label, Change button, multi-file picker FAB (`Select Files (%1$d)`), picker max-count toast, folder picker confirmation dialog, and network upload error/progress messages. *(No existing English strings modified, so no translation deletions required unless an existing key is edited.)*
- **`CHANGELOG.md`**:
  - Add batched `### Fixed` / `### Changed` entries under the current top version header at the end of `/implement` (no version bump).

---

## Data Model

```kotlin
sealed class ToolOutputDestination {
    abstract val displayLabel: String

    data class Local(
        val dirPath: String,
        override val displayLabel: String = dirPath
    ) : ToolOutputDestination()

    data class Network(
        val shareId: Long,
        val remotePath: String,
        override val displayLabel: String
    ) : ToolOutputDestination()
}
```
Stored in `tools_hub_prefs` (`ToolPreferencesManager`) under key `last_output_destination_json` as a compact JSON object (`{"type":"local","dirPath":"..."}` or `{"type":"network","shareId":123,"remotePath":"...","displayLabel":"..."}`).

---

## Dependencies
- No new third-party dependencies required. Uses existing UFM storage/network/rclone/SAF layers and Material 3 Expressive components.

---

## Test Plan
1. **Unit Tests (`./gradlew testGoogleMobileDebugUnitTest`):**
   - `ToolOutputDestinationTest`: JSON round-trip for `Local` and `Network`, invalid JSON fallback to `null`, SMB server-mode path stripping, and collision-safe filename generation.
   - Existing `tools/` unit tests (`ToolSearchEngine`, `PdfPageRangeParser`, `TargetSizeCalculator`, `CollageLayoutTemplates`).
2. **Build Verification:**
   - `./gradlew assembleGoogleMobileDebug` (and verify zero compile/resource errors across mobile & TV layouts).
3. **Manual Verification Checklist (Mobile & Android TV):**
   - **FR-01/FR-02:** Confirm **Tools** tile appears under **Utilities** on Main Menu, renders its subtitle properly, works inside a Custom Tile, and disappears in file/folder picker mode.
   - **FR-03–FR-08:** Open tools from each category (PDF Merge, PDF Split, Images to PDF, Photo Collage, Video Trim, Video Join, Audio Convert, Audio Join, Image Compress, EXIF Cleaner, GIF Creator) and verify every file picker opens UFM's internal Storage Browser (zero system SAF/media pickers), supports local + network/cloud files, and supports multi-select with FAB confirmation where applicable.
   - **FR-09–FR-11:** On Android TV, open Tools Hub, navigate down into the grid, scroll down, navigate back up to the top row, press D-pad Up, and verify focus returns cleanly to the active category button ("All", "PDF Tools", etc.) and then up to Search and Back.
   - **FR-12–FR-17:** On file-producing tools, verify inline Save Location shows the default/remembered folder, tapping Change opens UFM's internal folder picker (local + network/cloud), outputs are written to the chosen destination with non-colliding names, and the chosen folder is remembered on next launch.
   - **FR-18–FR-20:** Verify "Add Files", "Change", and all primary/secondary/cancel/toggle buttons follow UFMStandard on Mobile and 3-state Focused/Selected/Unfocused readability (including Colorblind Palette) on Android TV.

---

## Risks & Mitigations
- **Network/cloud staging temp cache growth:** Remote files picked via `NetworkBrowserActivity` are downloaded to `cacheDir/unified_picker` and remote outputs are staged in `cacheDir/ufm_tools/...`. → Clean up tool session temp dirs in `finally` blocks after `publishOutputFiles` completes/fails, and prune stale `unified_picker` cache files on picker launch.
- **Remembered save folder becomes unreachable (unmounted USB/SD or deleted network share):** → `resolveDefaultDestination()` validates local writability and repository existence before returning the remembered destination, falling back gracefully to source parent / `Downloads/UFM Tools`.
- **SMB server-mode share path mismatch:** → Apply UFM's standard server-mode prefix stripping (`smb_server_mode_stripping.md`) in `ToolFileStagingHelper.publishOutputFiles()` so server-mode SMB paths resolve to the correct share + relative path.
- **TV focus edge cases with empty search results or single-row categories:** → Wire `nextFocusUp` declaratively on both `recyclerTools` and `btnEmptyClearSearch`, plus `onTopRowFocusUp` in `ToolsHubAdapter`, covering both populated and empty grid states.
