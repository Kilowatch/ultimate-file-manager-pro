# Implementation Plan: Empty Folder Cleaner (Issue #69)

## Goals
Deliver a fast, safe, preview-first **Empty Folder Cleaner** for Mobile and Android TV across all store flavours (Google, Amazon, FOSS) that satisfies every requirement in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
- Live ground-truth bottom-up filesystem scan (works on both indexed and non-indexed Internal, SD Card/SAF, and USB OTG volumes).
- Detects **directly empty**, **`.nomedia`-only** (toggleable, default ON), and **nested empty** folder chains in a single pass.
- Protects `Android/` (`data`, `obb`, `media`), UFM internal directories, symlinks, unreadable directories, and (by default, toggleable) standard top-level Android user directories (`DCIM`, `Download`, `Pictures`, etc.).
- Dedicated `EmptyFolderCleanerActivity` (one Activity, Mobile + TV layouts) launched from **Storage Analyzer** (with storage volume selector) and **File Browser** (when 1 folder is selected, synced across Standalone, Tabbed, and Twin Window, respecting Toolbar Icons show/hide settings).
- Atomic bottom-up re-verified deletion (never `deleteRecursively()`) with automatic post-cleanup search index sync (`IndexingRepository.deleteByPathPrefix`).

---

## Architecture Overview

### 1. Pure Scanning & Safe Deletion Engine (`EmptyFolderCleanerEngine.kt`)
- **Zero `android.util.Log` calls** in the pure core logic (accepts an optional `log: (String) -> Unit` callback) so plain-JUnit unit tests run cleanly without Robolectric or `isReturnDefaultValues`.
- **Single-pass Post-Order DFS (`scan`)**:
  - Uses a `DirectoryAccessor` abstraction with two implementations:
    - `LocalFileAccessor` (standard `java.io.File` + `java.nio.file.Files.isSymbolicLink` on API 26+)
    - `SafDirectoryAccessor` (delegating to `SafTreeManager` when `SafTreeManager.isSafPath(path)` or `SafTreeManager.hasTreePermissionForPath(context, path)` is true)
  - Tracks canonical/visited directory paths + symlink detection (`Files.isSymbolicLink`) so symlinks and mount loops are never followed.
  - **Null-safe listing**: If `listChildren()` returns `null` (permission denied / I/O error), the folder is marked **non-empty / unreadable** so neither it nor any ancestor can ever be flagged as empty.
  - **Hard-excluded paths** (always skipped and mark parent non-empty):
    - `<volumeRoot>/Android/data`, `<volumeRoot>/Android/obb`, `<volumeRoot>/Android/media` (and `<volumeRoot>/Android` itself)
    - UFM internal directories (`.ufm_recycle_bin`, `.ufm_vault`, `.Trash`, `.ufm_tmp`, etc.)
  - **Soft-protected paths** (when `protectStandardFolders == true`, skipped at top-level of volume root):
    - `DCIM`, `Pictures`, `Movies`, `Music`, `Download`, `Documents`, `Alarms`, `Notifications`, `Ringtones`, `Podcasts`, `Audiobooks`, `Recordings`
  - **Classification per folder**:
    - `EMPTY`: 0 children.
    - `NOMEDIA_ONLY`: contains only a single regular file named `.nomedia` (case-insensitive check `name.equals(".nomedia", ignoreCase = true) && !isDirectory`), only when `includeNomediaOnly == true`.
    - `NESTED_EMPTY`: contains 1+ subdirectories that are all themselves empty/nomedia-only/nested-empty, plus optionally a `.nomedia` file (when `includeNomediaOnly == true`), and zero other files.
  - **Scan Root Rule**:
    - When `isVolumeRoot == true`, the root itself is NEVER added to results.
    - When `isVolumeRoot == false` (user selected a specific folder), the root IS added to results if it evaluates as empty / `.nomedia`-only / nested-empty.
  - Emits throttled `ScanProgress(scannedFolders, foundEmpty, currentPath)` updates and checks `coroutineContext.ensureActive()` for instant cancellation.
- **Safe Bottom-Up Atomic Deletion (`deleteSelected`)**:
  - Sorts selected candidates deepest-first (`depth DESC`, then `path.length DESC`).
  - For each candidate folder, right before deleting:
    1. Re-lists its live children (`null` → skip as unreadable/failed).
    2. Verifies every remaining child is either absent or (if `includeNomediaOnly == true`) a regular `.nomedia` file. If any other file or remaining subdirectory exists → **skip** (TOCTOU safe!).
    3. Deletes the `.nomedia` file (if present), then calls single-directory `delete()` (non-recursive — POSIX `rmdir` atomically refuses to remove a non-empty directory).
  - Returns `DeleteResult(deletedPaths, deletedNomediaCount, skippedPaths, errors)`.

### 2. State & Smart Parent/Child Checkbox Sync (`EmptyFolderCleanerViewModel.kt`)
- Holds `StateFlow<UiState>` surviving configuration changes (`Idle`, `Scanning`, `Results`, `Deleting`, `Completed`, `Error`).
- Manages cancellable `scanJob` and `deleteJob` on `Dispatchers.IO`.
- **Smart Selection Tree Rules**:
  - All discovered candidates start **checked** by default.
  - **Unchecking a folder `C`** automatically unchecks all of its ancestors (`B`, `A`) in the result list because keeping `C` means `B` and `A` will no longer be empty.
  - **Checking a folder `A`** automatically checks all of its descendants (`B`, `C`) in the result list because `A` can only be deleted if its empty subtree is also deleted.
  - **Select All / Deselect All** toggles all candidates atomically.
- **Post-Cleanup Index Sync**:
  - After `deleteSelected` returns `deletedPaths`, resolves `storageId` via `IndexingRepository.resolveStorageForPath(path)` and if the storage is indexed, calls `indexingRepository.deleteByPathPrefix(path)` for each deleted top-level deleted path (or batch-deletes deleted paths) so search & Storage Analyzer stay immediately in sync.

### 3. UI & Navigation (`EmptyFolderCleanerActivity.kt`)
- **One Activity, Two Layouts** following `UFMStandard`:
  - `activity_empty_folder_cleaner.xml` (Mobile: 56dp frosted header with back squircle, storage spinner in drive mode or target folder subtitle in folder mode, two glass toggle cards/chips for `.nomedia`-only & protect standard folders, live scan progress card with Cancel button, Select All / Deselect All + count bar, RecyclerView, bottom ExtendedFloatingActionButton "Clean Selected (N)").
  - `activity_empty_folder_cleaner_tv.xml` (TV: 72dp header, D-pad focusable drive spinner using `R.layout.item_tv_spinner_dropdown`, focusable toggle buttons/cards, Select All / Deselect All / Clean Selected buttons using `selector_tv_button` / `selector_tv_button_yellow`, focusable RecyclerView rows).
- **Row Interaction**:
  - Each row (`item_empty_folder.xml` / `item_empty_folder_tv.xml`) displays: Checkbox, Folder Name (bold), Full Location Path (secondary, ellipsized cleanly), Classification Badge (`Empty`, `.nomedia only`, `Nested empty`), and a secondary Open/Inspect icon button (or long-press) that launches `FileBrowserActivity` at that folder's path.
  - Tapping the row (or pressing D-pad Select on TV) toggles the checkbox via the ViewModel's smart parent/child sync.
- **Confirmation Dialog**:
  - Custom glass dialog (`dialog_empty_folder_confirm.xml` / `dialog_empty_folder_confirm_tv.xml`) using `MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)`, `bg_dialog_glass`, transparent window background, and embedded primary/secondary buttons (never `.setPositiveButton()`). Displays exact folder count + `.nomedia` file count to be permanently deleted.

---

## Files to Create

### Engine, Preferences, ViewModel, Adapter & Activity
1. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/EmptyFolderCleanerEngine.kt`**
   - **What:** Pure post-order DFS empty/nomedia folder scanner + safe bottom-up atomic deleter, plus `DirectoryAccessor` interface (`LocalFileAccessor`, `SafDirectoryAccessor`) and data models (`EmptyFolderKind`, `EmptyFolderCandidate`, `ScanOptions`, `ScanProgress`, `DeleteResult`).
   - **Key details:** No `android.util.Log` imports; symlink-safe; null-safe `listFiles()`; unit-testable with plain JUnit.
2. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/EmptyFolderCleanerPreferenceManager.kt`**
   - **What:** Persists `include_nomedia_only` (default `true`) and `protect_standard_folders` (default `true`) in SharedPreferences file `prefs_empty_folder_cleaner`.
   - **Key details:** Registered in `SettingsBackupManager.kt`.
3. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/EmptyFolderCleanerViewModel.kt`**
   - **What:** `AndroidViewModel` managing scan/delete coroutines, cancellation, `StateFlow` UI state, smart parent/child checkbox sync, Select All / Deselect All, and post-delete `IndexingRepository` sync.
4. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/EmptyFolderCleanerAdapter.kt`**
   - **What:** `ListAdapter` with `DiffUtil` rendering candidate rows for Mobile and TV (checkbox, folder name, full path, classification badge, secondary inspect button).
5. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/EmptyFolderCleanerActivity.kt`**
   - **What:** Single Activity supporting both **Drive Mode** (with storage volume selector spinner, launched from Storage Analyzer) and **Folder Mode** (scoped to a single selected folder, launched from File Browser).
   - **Key details:** Overrides `attachBaseContext` (`LocaleHelper.wrap(newBase)`), calls `enableEdgeToEdge()` + window inset handling, switches between mobile & TV layouts via `DeviceUtils.isTvDevice(this)`, returns `EXTRA_FOLDERS_DELETED` result for browser refresh.

### Layouts & Drawables
6. **`app/src/main/res/drawable/ic_empty_folder_cleaner.xml`**
   - **What:** Vector icon (24dp, tintable) representing empty folder cleanup (folder with broom/sparkle).
7. **`app/src/main/res/layout/activity_empty_folder_cleaner.xml`**
   - **What:** Mobile layout following `UFMStandard` (56dp frosted header, drive picker spinner, glass toggle bar, progress/empty states, selection bar, RecyclerView, Extended FAB).
8. **`app/src/main/res/layout/activity_empty_folder_cleaner_tv.xml`**
   - **What:** TV layout following `UFMStandard` (72dp header, TV drive spinner, D-pad focusable controls and action buttons, RecyclerView).
9. **`app/src/main/res/layout/item_empty_folder.xml`** & **`app/src/main/res/layout/item_empty_folder_tv.xml`**
   - **What:** Mobile and TV list item layouts with checkbox, folder name, full path, classification badge chip, and inspect button.
10. **`app/src/main/res/layout/dialog_empty_folder_confirm.xml`** & **`app/src/main/res/layout/dialog_empty_folder_confirm_tv.xml`**
    - **What:** UFMStandard glass confirmation dialogs with embedded primary/secondary buttons.

### Unit Tests
11. **`app/src/test/java/za/kilowatch/ultimatefilemanager/storage/EmptyFolderCleanerEngineTest.kt`**
    - **What:** Plain-JUnit tests covering: directly empty folders, `.nomedia`-only folders (toggle ON/OFF), `.nomedia` as directory edge case, folder with `.nomedia` + another hidden file (`.git`), deeply nested chains (`A/B/C`), unreadable directory (`null` listing) preventing parent deletion, protected `Android/` & standard top-level folders, volume root never deleted vs selected folder root included, symlink loop prevention, and TOCTOU concurrent file creation during deletion.

---

## Files to Modify

### Manifest & Storage Analyzer Entry Point
1. **`app/src/main/AndroidManifest.xml`**
   - Register `EmptyFolderCleanerActivity` (matching `FolderDuplicateFinderActivity` config).
2. **`app/src/main/res/layout/fragment_analyzer_overview.xml`** & **`app/src/main/res/layout/fragment_analyzer_overview_tv.xml`**
   - Add a glass action card ("Empty Folder Cleaner" with `ic_empty_folder_cleaner`, title, subtitle, and chevron/action indicator) visible on both indexed and non-indexed drives.
3. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerActivity.kt`**
   - Wire the new Empty Folder Cleaner card in `OverviewTabFragment` to launch `EmptyFolderCleanerActivity` pre-targeted to the currently selected drive (passing `EXTRA_DRIVE_PATH`, `EXTRA_STORAGE_ID`, and `EXTRA_IS_DRIVE_MODE = true`).

### File Browser Tools FAB & Floating Quick Action Bar (4-Browser Sync)
4. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`** (and its TV toolbar layout XML where `btnDuplicateFinder` is declared)
   - Add `btnEmptyFolderCleaner` / Tools FAB / Floating Quick Action Bar entry when `count == 1 && selected.first().isDirectory && pm.isIconEnabled(this, pm.KEY_EMPTY_FOLDER_CLEANER)` (no `isSelFolderIndexed` gate!).
   - Register `emptyFolderCleanerLauncher` (`registerForActivityResult`) to refresh the current directory if folders were deleted.
5. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt`** (and its TV fragment toolbar layout XML where `btnDuplicateFinder` is declared)
   - Identical self-contained wiring for Tabbed & Twin Window local/SAF tabs (zero concrete Activity casts; uses Fragment's `registerForActivityResult`).
6. **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt`** & **`NetworkBrowserFragment.kt`**
   - Audit quick-action rendering to ensure `ACTION_EMPTY_FOLDER_CLEANER` is cleanly excluded/hidden for network & cloud shares (out of scope for local-only cleaner, matching `duplicate_finder` and `large_files_finder`).

### UFM Registration Checklists (Icons, Toolbar, Backup, Strings)
7. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsPreferenceManager.kt`**
   - Add `KEY_EMPTY_FOLDER_CLEANER = "pref_icon_empty_folder_cleaner"` and `ACTION_EMPTY_FOLDER_CLEANER = "empty_folder_cleaner"` (default enabled, matching `KEY_DUPLICATE_FINDER` / `KEY_LARGE_FILES_FINDER`).
8. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsActivity.kt`**
   - Register `ToolbarItem`, `QuickActionDef`, and key↔action mapping for Empty Folder Cleaner.
9. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationManager.kt`**
   - Add `R.drawable.ic_empty_folder_cleaner` to `ALL_BUILTIN_ICONS`.
10. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationActivity.kt`**
    - Add `IconItemData("toolbar_empty_folder_cleaner", ...)` in the Toolbar Icons category.
11. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconPackExportActivity.kt`**
    - Add `"toolbar_empty_folder_cleaner"` to the toolbar export category.
12. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`**
    - Register `"prefs_empty_folder_cleaner"` in `getAvailableBackupItems()` and `parseBackupContent()`.
13. **`app/src/main/res/values/strings.xml`**
    - Add all translatable strings (`action_empty_folder_cleaner`, `toolbar_desc_empty_folder_cleaner`, `backup_pref_empty_folder_cleaner`, cleaner UI titles, badges, toggles, dialogs, summaries, empty/error states). *(Final task runs `python -u translate_strings.py verify`.)*

---

## Data Model

```kotlin
enum class EmptyFolderKind {
    EMPTY,          // 0 direct children
    NOMEDIA_ONLY,   // Contains only a regular .nomedia file
    NESTED_EMPTY    // Contains only empty / nomedia-only / nested-empty subfolders (+ optional .nomedia)
}

data class EmptyFolderCandidate(
    val path: String,
    val name: String,
    val parentPath: String,
    val depth: Int,
    val kind: EmptyFolderKind,
    val hasDirectNomedia: Boolean,
    val isSaf: Boolean = false
)

data class ScanOptions(
    val includeNomediaOnly: Boolean = true,
    val protectStandardFolders: Boolean = true,
    val isVolumeRoot: Boolean = true,
    val volumeRootPath: String
)

data class ScanProgress(
    val scannedFolders: Int,
    val foundCount: Int,
    val currentPath: String
)

data class DeleteResult(
    val deletedFolders: List<String>,
    val deletedNomediaCount: Int,
    val skippedPaths: List<String>,
    val errorMessages: List<String>
)
```

- **SharedPreferences (`prefs_empty_folder_cleaner`):**
  - `include_nomedia_only: Boolean = true`
  - `protect_standard_folders: Boolean = true`
- **No Room schema changes required** — uses existing `IndexingRepository.deleteByPathPrefix(...)` for post-cleanup sync.

---

## Dependencies
- **None.** Uses existing AndroidX, Material 3, Coroutines, `SafTreeManager`, and `IndexingRepository`. Zero third-party library additions, zero R8/ProGuard impact, and zero license/policy changes required.

---

## Test Plan
- **Unit Tests (`EmptyFolderCleanerEngineTest`):**
  - Directly empty, `.nomedia`-only (ON/OFF), `.nomedia` directory edge case, `.nomedia` + hidden file (`.git`) preserved, nested empty chains (`A/B/C`), unreadable directory (`null` listing) fails safe, protected `Android/` & standard top-level dirs (ON/OFF), volume root never deleted vs folder root included, symlink loop skipped, TOCTOU concurrent file creation skipped safely.
- **ViewModel Tests (selection sync):**
  - Unchecking child `C` unchecks `B` and `A`; checking `A` checks `B` and `C`; Select All / Deselect All; cancel mid-scan.
- **Manual / On-Device Verification (Mobile + Android TV):**
  - Storage Analyzer card → launches Activity on both indexed & non-indexed drives; switching drives rescans cleanly.
  - File Browser (Standalone, Tabbed, Twin Window) → appears only when 1 folder is selected & enabled in Toolbar Icons settings; toggling off in Toolbar Icons hides it everywhere.
  - Deleting folders updates File Browser list and removes entries from Search on indexed volumes.
  - D-pad navigation & focus highlight verified on Android TV.

---

## Risks & Mitigations
- **TOCTOU race (another app writes a file between scan and delete)** → Re-verify folder contents immediately before each deletion and use non-recursive `delete()` (POSIX `rmdir` atomically rejects non-empty directories).
- **Unreadable restricted dirs (`Android/data`) looking empty** → Treat `listFiles() == null` explicitly as unreadable/non-empty and hard-exclude `Android/data`, `Android/obb`, `Android/media`.
- **SAF performance on large SD/OTG trees** → Stream live progress with a Cancel button on `Dispatchers.IO` so the UI never freezes.
- **Stale search index after cleanup** → Invoke `IndexingRepository.deleteByPathPrefix` for every deleted folder on indexed volumes.
- **Flavour resource overrides** → Audited `app/src/foss/res/` — no analyzer or file-browser layout overrides exist.
