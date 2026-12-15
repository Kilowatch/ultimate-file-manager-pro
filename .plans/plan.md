# Implementation Plan: Duplicate Finder & Storage Analyzer Enhancements (Issue #81)

## Goals
Deliver all four enhancements from GitHub Issue #81 across both **Mobile** and **Android TV** and all store flavours (**Google Play**, **Amazon**, **FOSS / F-Droid**), as defined in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
1. **File Details & Actions** in both the Storage Analyzer Duplicates tab and Folder Duplicate Finder (view full untruncated path & metadata, Open File, Open Containing Folder, Delete single file, preserving other selections).
2. **Selectable Detection Methods** (**Size + Name**, **Content Checksum / Hash**, **Perceptual Similarity (Images)**) with cancellable progress feedback and persistence.
3. **Inline Minimum File Size Filter** (**All**, **>= 100 KB**, **>= 1 MB**, **>= 5 MB**, **>= 10 MB**, **>= 50 MB**, **Custom...** with **MB / GB / TB** decimal support) on both duplicate-cleaning screens, reconciling selections so hidden files are never bulk-deleted.
4. **Manual Re-indexing** button in the Storage Analyzer header (Mobile & TV) to trigger a fresh filesystem re-index and refresh all 6 analyzer tabs.
5. **UFMStandard & Android TV Compliance:** Full D-pad navigation and Focused / Selected (Unfocused) / Unfocused readability across all new controls and dialogs.

---

## Architecture Overview

### 1. Detection Engine & Perceptual Similarity
- **`StorageAnalyzerEngine.kt`** (`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerEngine.kt`) will support a `DuplicateDetectionMethod` enum (`SIZE_AND_NAME`, `CONTENT_HASH`, `PERCEPTUAL_SIMILARITY`) for both storage-wide (`getDuplicateGroupsReport`) and folder-scoped (`getDuplicateGroupsReportForFolder`) scans.
  - **Size + Name (`SIZE_AND_NAME`, default):** Fast in-memory/SQL grouping of `FileIndex` entries by `(size, filename)` (zero file I/O).
  - **Content Checksum / Hash (`CONTENT_HASH`):** Reuses the existing two-phase MD5 pipeline (64 KB quick-hash SQL pre-filter + full-file MD5 verification up to `FULL_HASH_MAX_BYTES`), adding coroutine `ensureActive()` cancellation checks and progress callbacks.
  - **Perceptual Similarity (`PERCEPTUAL_SIMILARITY`):** Uses a new offline, zero-dependency `PerceptualImageHasher` helper computing 64-bit difference hashes (dHash) on downsampled `9x8` grayscale bitmaps via `BitmapFactory` (supporting both `File` and `SafTreeManager.openInputStream`). Groups images with Hamming distance `<= 8` (~87.5%+ visual similarity) via connected-component clustering, recording `similarityPercent` on `DuplicateGroup`.
- **Persistence:** `DuplicateRetentionManager.kt` (`PREFS_NAME = "prefs_duplicate_retention"`, already registered in `SettingsBackupManager.kt`) will store `KEY_DETECTION_METHOD` (default `SIZE_AND_NAME`), `KEY_MIN_SIZE_BYTES` (default `0L`), and `KEY_MIN_SIZE_PRESET` (default `"all"`).

### 2. Shared Duplicate UI, Filtering & File Actions
To avoid duplicating dialog, filtering, and file-action logic between `StorageAnalyzerActivity` (Duplicates tab) and `FolderDuplicateFinderActivity`:
- **`DuplicateCleanerUiHelper.kt`** (new shared helper in `storage/`) will encapsulate:
  - Filtering `List<DuplicateGroup>` by `minSizeBytes` (retaining only files `>= minSizeBytes` and groups with `size >= 2`) and reconciling `AnalyzerDuplicateAdapter.checkedFiles` so filtered-out files are never silently bulk-deleted.
  - Showing the **Custom Minimum Size** dialog (`dialog_duplicate_custom_size(_tv).xml`) with decimal validation and **MB / GB / TB** unit selection.
  - Showing the **File Details & Actions** dialog (`dialog_duplicate_file_actions(_tv).xml`) displaying name, full untruncated path (scrollable + copyable), formatted & exact byte size, last modified timestamp, and match context (checksum or similarity %), plus **Open File** (`ProtectedFileOpener.openFile` + `FileProvider`), **Open Containing Folder** (`FileBrowserActivity` with `EXTRA_INITIAL_PATH` & `EXTRA_FOCUS_PATH`), and **Delete File** (confirmation + single-file deletion).
- **`AnalyzerDuplicateAdapter.kt`** will add an `onFileInfoClick: ((FileIndex) -> Unit)?` callback wired to:
  - A dedicated Info/Actions icon button (`R.id.btnDupFileInfo`) on each file row (`item_analyzer_duplicate_file(_tv).xml`), and
  - Long-press on the file row (`itemView.setOnLongClickListener`), while normal row tap continues toggling `checkDupFile`.

### 3. Manual Re-indexing in Storage Analyzer
- **`StorageAnalyzerViewModel.kt`** will add `reindexAndAnalyze(storageId, storagePath, storageType)` (guarded against concurrent runs via `_isReindexing: StateFlow<Boolean>`), calling `IndexingRepository` / `FileIndexingService` to clear stale index entries for `storageId`, run `firstTimeFullIndex(...)`, and then invoke `analyze(...)` to refresh all 6 tabs.
- **`StorageAnalyzerActivity.kt`** will add `R.id.btnReindex` (`ic_refresh`) to both `activity_storage_analyzer.xml` (40dp frosted squircle) and `activity_storage_analyzer_tv.xml` (48dp `selector_tv_icon_btn`, D-pad focusable), disabling/animating it while `_isReindexing` is true.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/PerceptualImageHasher.kt`
- **What:** Offline, zero-dependency perceptual image hasher using 64-bit dHash (`9x8` grayscale downsample via `BitmapFactory`).
- **Key details:**
  - `fun computeDHash(context: Context, filePath: String): Long?` — supports `File` and `SafFile` (`SafTreeManager.openInputStream`), skips unreadable/corrupted images safely.
  - `fun hammingDistance(h1: Long, h2: Long): Int` (`java.lang.Long.bitCount(h1 xor h2)`).
  - `fun similarityPercent(distance: Int): Int` (`((64 - distance) * 100) / 64`).
  - `fun isSupportedImage(file: FileIndex): Boolean`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/DuplicateCleanerUiHelper.kt`
- **What:** Shared UI helper for `StorageAnalyzerActivity` and `FolderDuplicateFinderActivity` covering inline size filtering, Custom Size dialog, and File Details & Actions dialog.
- **Key details:**
  - `fun filterGroupsByMinSize(groups: List<DuplicateGroup>, minSizeBytes: Long): List<DuplicateGroup>`
  - `fun showCustomSizeDialog(context: Context, isTv: Boolean, currentMinBytes: Long, onSizeConfirmed: (Long) -> Unit)`
  - `fun showFileActionsDialog(activity: AppCompatActivity, scope: LifecycleCoroutineScope, isTv: Boolean, file: FileIndex, group: DuplicateGroup, onFileDeleted: (FileIndex) -> Unit)`
  - Uses `ProtectedFileOpener.openFile`, `FileBrowserActivity` (`EXTRA_INITIAL_PATH`, `EXTRA_FOCUS_PATH`), and `RecycleBinManager` / `SafTreeManager` / `ShizukuShellWrapper` / `File.delete()`.

### `app/src/main/res/layout/dialog_duplicate_custom_size.xml` & `dialog_duplicate_custom_size_tv.xml`
- **What:** `UFMStandard` glassmorphic dialogs (`bg_dialog_glass`, embedded stacked buttons) for entering a decimal threshold (`TextInputLayout` OutlinedBox + `numberDecimal` `TextInputEditText`) and selecting **MB**, **GB**, or **TB** (`item_dropdown_popup` on Mobile; `selector_tv_button` / `item_tv_spinner_dropdown` on TV).

### `app/src/main/res/layout/dialog_duplicate_file_actions.xml` & `dialog_duplicate_file_actions_tv.xml`
- **What:** `UFMStandard` glassmorphic dialogs modeled on `dialog_analyzer_large_file_actions(_tv).xml`, displaying file name, full untruncated scrollable/copyable path, formatted + exact byte size, modified date, match context (hash / similarity %), and action rows (**Open File**, **Open Containing Folder**, **Delete File**, **Cancel**).

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerEngine.kt`
- **What:** Add `DuplicateDetectionMethod` enum (`SIZE_AND_NAME`, `CONTENT_HASH`, `PERCEPTUAL_SIMILARITY`), extend `DuplicateGroup` with `detectionMethod` and `similarityPercent: Int? = null`, and implement method-dispatching + cancellable progress callbacks in `getDuplicateGroupsReport(...)` and `getDuplicateGroupsReportForFolder(...)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/FileIndexDao.kt`
- **What:** Add lightweight query `getAllNonDirFilesForStorage(storageId: String): List<FileIndex>` (or folder-scoped variant) to support fast `SIZE_AND_NAME` and `PERCEPTUAL_SIMILARITY` grouping without touching disk for non-matching files.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/DuplicateRetentionManager.kt`
- **What:** Add persistence helpers for `KEY_DETECTION_METHOD` (default `SIZE_AND_NAME`) and `KEY_MIN_SIZE_BYTES` (default `0L`) inside `"prefs_duplicate_retention"` (already backed up by `SettingsBackupManager.kt`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerViewModel.kt`
- **What:**
  - Add `detectionMethod: StateFlow<DuplicateDetectionMethod>`, `minSizeBytes: StateFlow<Long>`, `scanProgress: StateFlow<Pair<Int, Int>?>`, and `isReindexing: StateFlow<Boolean>`.
  - Add `setDetectionMethod(method)`, `setMinSizeBytes(bytes)`, `cancelDuplicateScan()`, and `reindexAndAnalyze(storageId, storagePath, storageType)`.
  - Ensure `analyze(...)` uses the persisted/selected `DuplicateDetectionMethod`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FolderDuplicateFinderViewModel.kt`
- **What:**
  - Add `detectionMethod`, `minSizeBytes`, `scanProgress`, and explicit `scanJob: Job?` cancellation (`cancelScan()`).
  - Add `setDetectionMethod(method)` and `setMinSizeBytes(bytes)` so changing method or filter re-evaluates/filters cleanly.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/AnalyzerDuplicateAdapter.kt`
- **What:**
  - Add `var onFileInfoClick: ((FileIndex) -> Unit)? = null`.
  - Wire `R.id.btnDupFileInfo` click and `vh.itemView.setOnLongClickListener` to `onFileInfoClick?.invoke(fi)`.
  - Add `reconcileSelectionWithVisibleGroups(visibleGroups: List<DuplicateGroup>)` to drop any `checkedFiles` not present in visible filtered groups.
  - Display similarity badge/label when `group.detectionMethod == PERCEPTUAL_SIMILARITY`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerActivity.kt`
- **What:**
  - Wire `R.id.btnReindex` in toolbar to `viewModel.reindexAndAnalyze(...)`, disabling/showing progress while `isReindexing`.
  - Extend `DuplicateTabHost` / `DuplicatesTabFragment` with detection method selector, inline minimum size filter (presets + Custom), cancellable progress bar, empty-filter state with quick reset, and `onFileInfoClick` -> `DuplicateCleanerUiHelper.showFileActionsDialog(...)`.
  - Update TV `dispatchKeyEvent` / `nextFocus*` so D-pad navigation flows smoothly through `btnReindex`, method/filter controls, list items, and `fabDeleteDuplicates`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FolderDuplicateFinderActivity.kt`
- **What:**
  - Wire detection method selector, inline minimum size filter (presets + Custom), cancellable scan progress, empty-filter state, and `onFileInfoClick` -> `DuplicateCleanerUiHelper.showFileActionsDialog(...)`.
  - Ensure single-file deletion updates `hasDeletedFiles = true` and `RESULT_OK` on exit.

### Layouts & Drawables (`app/src/main/res/`)
- `activity_storage_analyzer.xml` & `activity_storage_analyzer_tv.xml`: Add `R.id.btnReindex` (`ic_refresh`) in toolbar.
- `fragment_analyzer_list.xml`: Add inline detection method + minimum size filter bar (`R.id.layoutDuplicateFilters`) and cancel button inside `R.id.layoutVerifying`.
- `activity_folder_duplicate_finder.xml` & `activity_folder_duplicate_finder_tv.xml`: Add inline detection method + minimum size filter bar (`R.id.layoutDuplicateFilters`) and cancel button inside `R.id.layoutVerifying`.
- `item_analyzer_duplicate_file.xml` & `item_analyzer_duplicate_file_tv.xml`: Add `R.id.btnDupFileInfo` (`ic_eye_preview` or new `ic_info` registered per checklist) with proper TV D-pad focusability (`selector_tv_icon_btn`).
- `app/src/main/res/values/strings.xml`: Add all new translatable strings (method names, size presets, MB/GB/TB units, file details labels, re-index strings, empty/error states). Run `python -u translate_strings.py verify` after editing.

---

## Data Model
- `enum class DuplicateDetectionMethod(val key: String) { SIZE_AND_NAME("size_name"), CONTENT_HASH("content_hash"), PERCEPTUAL_SIMILARITY("perceptual_similarity") }`
- `DuplicateGroup` extended with:
  - `val detectionMethod: DuplicateDetectionMethod = DuplicateDetectionMethod.CONTENT_HASH`
  - `val similarityPercent: Int? = null`
- `FileIndexDao`: read-only `SELECT * FROM file_index WHERE storageId = :storageId AND isDirectory = 0` (no Room schema migration required).

---

## Dependencies
- No new third-party dependencies required. All hashing (`java.security.MessageDigest`) and perceptual image hashing (`android.graphics.BitmapFactory` + 64-bit dHash) use built-in Android/Java APIs, ensuring 100% offline compatibility across Google Play, Amazon, and FOSS builds.

---

## Test Plan
- **Unit Tests (JVM):**
  - `PerceptualImageHasher`: Hamming distance, similarity percentage, supported image extension check.
  - `DuplicateCleanerUiHelper.filterGroupsByMinSize`: filtering thresholds, dissolving groups `< 2` files, selection reconciliation.
  - `StorageAnalyzerEngine` `SIZE_AND_NAME` grouping logic.
- **Build & Verification:**
  - `./gradlew assembleGoogleDebug`, `./gradlew assembleFossDebug`, `./gradlew testGoogleDebugUnitTest`.
- **Manual / Device Verification (Mobile & Android TV):**
  - Verify File Details & Actions (full path, Open File, Open Containing Folder, Delete single file, selection preservation) on both Storage Analyzer Duplicates tab and Folder Duplicate Finder.
  - Verify switching between Size + Name, Content Checksum/Hash, and Perceptual Similarity (with cancel during scan).
  - Verify Inline Size Filter presets (`All`, `>= 100 KB`, `>= 1 MB`, `>= 5 MB`, `>= 10 MB`, `>= 50 MB`) and `Custom...` (`MB / GB / TB`, decimal validation) + bulk delete safety.
  - Verify Manual Re-index button in Storage Analyzer refreshes all 6 tabs.
  - Verify Android TV D-pad focus (yellow highlight + dark text), unfocused selected chips/buttons (accent surface + 2dp border + white text), and unfocused readability.

---

## Risks & Mitigations
- **Perceptual Similarity OOM / Slowness on large galleries:** Mitigated by `BitmapFactory.inJustDecodeBounds` + `inSampleSize` downsampling to `9x8`, coroutine cancellation (`ensureActive()`), and skipping corrupted images.
- **Bulk delete deleting filtered-out files:** Mitigated by reconciling `adapter.checkedFiles` against visible filtered groups whenever `minSizeBytes` changes.
- **TV D-pad focus traps with new inline filter/info buttons:** Mitigated by explicit `focusable="true"`, `selector_tv_button` / `selector_tv_icon_btn`, and testing D-pad traversal across header, tabs, filters, file rows, info buttons, and FAB.
