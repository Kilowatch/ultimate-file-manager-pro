# Implementation Plan: Recycle Bin Undo, Storage Analyzer Light Mode Fixes & Custom Minimum Size Units (Issue #90)

## Goals
Implement all requirements from [spec.md](file:///F:/Share/UFM/.plans/spec.md) for [GitHub issue #90](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/90):
1. Show a transient **Undo** banner whenever one or more items are moved to the Recycle Bin across **Standalone**, **Tabbed**, and **Twin Window** file browsers and **Storage Analyzer** (Mobile & Android TV, all store flavours), restoring the entire moved batch on Undo and refreshing the view immediately.
2. Fix the dark/unreadable `"Internal Storage"` storage selector dropdown in **Storage Analyzer** Light Mode and resolve all audited Light Mode contrast issues across Storage Analyzer layouts, TV dialogs, and item cards with zero Dark/AMOLED regressions.
3. Replace **TB** with **KB** (units: **KB**, **MB**, **GB**) everywhere the **Custom Minimum Size** dialog is used in Storage Analyzer (`StorageAnalyzerActivity` and `FolderDuplicateFinderActivity`), preserving `MB` as the default selected unit and updating unit tests and translations.

## Architecture Overview

### 1. Recycle Bin Undo Flow
- Change `RecycleBinDao.insert(entity)` from returning `Unit` to returning `Long` (Room generated row ID).
- Expose ID-returning soft-delete helpers on `RecycleBinManager` (`moveToTrashWithId(...)` and `moveNetworkToTrashWithId(...)`) while keeping existing `Boolean`-returning wrappers (`moveToTrash`, `moveNetworkToTrash`) for any callers that do not need Undo.
- Extend `DeleteExecutionSummary` in `DeleteFlowDialogHelper` with `val movedTrashIds: List<Long> = emptyList()` so all callers of `deleteLocalItemsWithRules` / `deleteNetworkItemsWithRules` automatically receive the exact IDs moved to trash in that operation.
- Add a small shared helper `RecycleBinUndoHelper.kt` providing a consistent styled **Undo** `Snackbar`:
  - Uses existing glass/theme tokens (`R.color.ufm_surface_variant`, `R.color.ufm_text_primary`, `R.color.ufm_primary` on Mobile; standard yellow focus highlight with dark text on Android TV when D-pad focuses the action button).
  - Runs `RecycleBinManager.restoreByIdsDetailed(trashIds)` on `Dispatchers.IO` (lifecycle-scoped, non-blocking).
  - Handles partial/full failure explicitly using existing `recycle_bin_restored_count` / `recycle_bin_restored_partial` / error messages.
  - Invokes the caller's `onRestored()` callback to refresh the active listing or analyzer view immediately.
  - For consecutive deletes, dismisses/replaces the previous active snackbar cleanly via the standard Snackbar queue/reference.
  - Only invoked when `trashIds.isNotEmpty()` (never on permanent delete, failed delete, or when Recycle Bin is disabled).
- On Android TV, ensure the snackbar action button is `isFocusable = true` and applies focus highlight styling respecting `ColorblindPalette` so D-pad users can reach and activate Undo cleanly.

### 2. Storage Analyzer Light Mode Fixes
- **Root cause fix (`activity_storage_analyzer.xml:123`):** Replace hardcoded `android:popupBackground="#FF0A1628"` on `spinnerDrive` with the existing theme-aware `@drawable/bg_dropdown_glass` (backed by `@color/dialog_glass_bg`: `#F2FFFFFF` light / `#F2142640` dark + `@color/mobile_glass_stroke`).
- **TV glass card fix (`bg_tv_glass_card.xml:6`):** Replace hardcoded opaque dark `<solid android:color="#F81A1D27" />` with theme-aware `@color/tv_glass_white_10` or `@color/dialog_glass_bg` so `dialog_duplicate_file_actions_tv.xml` (`txtFullPath`, `txtMatchContext`) is legible in both Light and Dark modes.
- **TV danger button unfocused readability:** Replace hardcoded `@android:color/white` / `Color.WHITE` text and icon tint on buttons using `@drawable/selector_tv_button_danger` (which uses translucent `@color/tv_glass_white_10` = `#1A000000` in Light Mode) with a theme-aware selector (`@color/tv_button_text_selector` / `@color/selector_tv_icon_tint_yellow` or a dedicated danger button text selector that is dark in Light Mode unfocused, white in Dark Mode unfocused, and high-contrast when focused).
- **Medium/low contrast amber text:** Replace hardcoded `#FFA726` / `#FFFFA726` badge and warning text colors in `item_analyzer_duplicate_group*.xml`, `item_analyzer_duplicate_file*.xml`, and `item_analyzer_incomplete_file*.xml` with a theme-aware amber/warning color (`?attr/ufmRiskModerate` or a day/night color resource) that achieves legible contrast on light cards.
- **Drive spinner selected item consistency:** Update `item_drive_spinner_selected.xml:57` from `android:tint` to `app:tint` for consistent VectorDrawable tinting across API levels.

### 3. Custom Minimum Size Units (KB / MB / GB)
- Update `DuplicateCleanerUiHelper.SizeUnit` from `[MB, GB, TB]` to `[KB, MB, GB]` with binary 1024-based multipliers (`KB = 1024L`, `MB = 1024L * 1024L`, `GB = 1024L * 1024L * 1024L`).
- Update `showCustomSizeDialog(...)`:
  - **Mobile:** Populate spinner with `[KB, MB, GB]`, map `0 -> KB, 1 -> MB, 2 -> GB`, and call `spinner?.setSelection(1)` so **MB** remains the default.
  - **Android TV:** Update `dialog_duplicate_custom_size_tv.xml` buttons to `btnUnitKb`, `btnUnitMb`, `btnUnitGb` with equal weights, keeping `MB` initially selected (`isSelected = true`).
- Update `strings.xml`: add `dup_custom_size_unit_kb` (`KB`) and remove `dup_custom_size_unit_tb`. Delete `dup_custom_size_unit_tb` from all 18 non-English `app/src/main/res/values-*/strings.xml` files per `.agents/AGENTS.md`.
- Update `DuplicateEnhancementsTest.kt` to test `SizeUnit.KB` and overflow with `SizeUnit.GB`.

```mermaid
flowchart LR
    A["User deletes item(s) to Recycle Bin"] --> B["RecycleBinDao.insert() returns row ID (Long)"]
    B --> C["RecycleBinManager / DeleteFlowDialogHelper returns movedTrashIds"]
    C --> D{"movedTrashIds non-empty?"}
    D -- "No (permanent / failed)" --> E["Normal message only"]
    D -- "Yes" --> F["RecycleBinUndoHelper.showUndoSnackbar()"]
    F -- "User taps/presses Undo" --> G["RecycleBinManager.restoreByIdsDetailed(movedTrashIds) on IO"]
    G --> H["Refresh active browser/analyzer + show restored/partial feedback"]
```

## Files to Create
### `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinUndoHelper.kt` — Shared Recycle Bin Undo Snackbar helper
- **What:** Centralizes showing the transient `"Moved to Recycle Bin"` snackbar with an **Undo** action across Standalone, Tabbed, Twin Window, and Storage Analyzer (Mobile & Android TV).
- **Key details:**
  - `showUndoSnackbar(anchorView: View, activity: AppCompatActivity, movedIds: List<Long>, message: String, isTv: Boolean, onRestored: () -> Unit)` (plus convenience overload for `Fragment` checking `isAdded`).
  - Uses `5000` ms duration on Mobile and `8000` ms on Android TV, with theme-aware styling (`ufm_surface_variant`, `ufm_text_primary`, `ufm_primary` on mobile).
  - On TV (`isTv`), configures the action button to be D-pad focusable with standard yellow focus background / dark text (respecting `ColorblindPalette`).
  - Launches restoration on `activity.lifecycleScope` with `Dispatchers.IO`, calling `RecycleBinManager.restoreByIdsDetailed(movedIds, skipExisting = true)` so conflicting items are skipped, kept safely in the Recycle Bin, and reported clearly without overwriting.
  - Posts result feedback: full success calls `onRestored()` + brief restored confirmation; partial/full failure calls `onRestored()` (if any succeeded) + error/partial snackbar (`recycle_bin_restored_partial` / restore failure string).
  - Keeps track of the active `Snackbar` via `WeakReference` to dismiss cleanly if a new delete occurs or the host leaves.

## Files to Modify

### Area 1 — Recycle Bin Undo

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinDao.kt`
- **What:** Change `insert(entity: RecycleBinEntity)` (lines 11–12) return type from `Unit` to `Long`.
- **Key details:** Room automatically returns the newly inserted SQLite row ID.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinManager.kt`
- **What:** Add `moveToTrashWithId(...) : Long?` (lines 62–178) and `moveNetworkToTrashWithId(...) : Long?` (lines 182–244), capturing the `Long` returned by `dao.insert(...)` on success and returning `null` on failure.
- **Key details:** Keep existing `moveToTrash(...)` and `moveNetworkToTrash(...)` delegating (`!= null`) so untouched callers keep compiling without churn. Add `skipExisting: Boolean = false` (default `false` to preserve existing Recycle Bin screen behavior) to `restore(...)` / `restoreLocal(...)` / `restoreByIdsDetailed(...)` so Undo skips any item whose original path already exists, keeps it in the Recycle Bin, and records it in `failedIds` (or `conflictIds`) for user feedback.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/DeleteFlowDialogHelper.kt`
- **What:** Add `val movedTrashIds: List<Long> = emptyList()` to `DeleteExecutionSummary` (lines 33–37).
- **Key details:** In `deleteLocalItemsWithRules` (line 266) and `deleteNetworkItemsWithRules` (line 329), call `moveToTrashWithId` / `moveNetworkToTrashWithId` and collect non-null IDs into `movedTrashIds`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/FileBrowserActivity.kt`
- **What:** Capture moved IDs in `performDelete` (line 4505) via `moveToTrashWithId`.
- **Key details:** When `movedIds.isNotEmpty()`, call `RecycleBinUndoHelper.showUndoSnackbar(...)` with `onRestored = { refreshCurrentDirectory() }` (replacing plain `showPremiumSnackbar` for that case). Permanent delete path keeps plain snackbar.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/NetworkBrowserActivity.kt`
- **What:** In `performNetworkDelete` (lines 5516–5524), when `summary.movedTrashIds.isNotEmpty()`, call `RecycleBinUndoHelper.showUndoSnackbar(...)` refreshing the current network listing on restore.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/NetworkBrowserFragment.kt`
- **What:** In `performNetworkDelete` (lines 2744–2754), when `summary.movedTrashIds.isNotEmpty()`, show `RecycleBinUndoHelper.showUndoSnackbar(...)` anchored to the fragment root view instead of `Toast.makeText(...)`, refreshing the fragment listing on restore.
- **Key details:** Zero concrete Activity casts (`(activity as? NetworkBrowserActivity)`) per the Fragment rule.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/TabbedBrowserActivity.kt`
- **What:** In `executeTabbedLocalDelete` (lines 2336–2342) and `executeTabbedNetworkDelete` (lines 2430–2436), use `RecycleBinUndoHelper.showUndoSnackbar(...)` when `summary.movedTrashIds.isNotEmpty()`, refreshing the affected tab fragment on restore.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/TwinWindowActivity.kt`
- **What:** In `performDelete` (lines 1477–1494), use `RecycleBinUndoHelper.showUndoSnackbar(...)` when `summary.movedTrashIds.isNotEmpty()`, refreshing the source pane fragment on restore.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerActivity.kt`
- **What:** Capture moved IDs in batch duplicate delete (line 1037) and single large-file delete `executeDeleteLargeFile` (line 1268).
- **Key details:** When items are moved to Recycle Bin (not permanently deleted), attach `RecycleBinUndoHelper.showUndoSnackbar(...)` to the duplicate completion dialog's dismiss listener (and show directly on single large-file delete where no dialog is shown), refreshing the analyzer list/state on restore.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FolderDuplicateFinderActivity.kt`
- **What:** Capture moved IDs in batch folder duplicate delete (line 651) and show `RecycleBinUndoHelper.showUndoSnackbar(...)` when items were moved to Recycle Bin, refreshing the duplicate results on restore.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/DuplicateCleanerUiHelper.kt`
- **What:** In `executeSingleDelete` (line 550), capture moved ID via `moveToTrashWithId` and pass it back via callback (or optional `onFileTrashed: ((File, Long?) -> Unit)?`) so callers can display Undo snackbar without coupling the helper to an Activity.

---

### Area 2 — Storage Analyzer Light Mode Fixes

#### `app/src/main/res/layout/activity_storage_analyzer.xml`
- **What:** Line 123: change `android:popupBackground="#FF0A1628"` to `android:popupBackground="@drawable/bg_dropdown_glass"`.
- **Key details:** Fixes the primary reported screenshot bug (dark navy popup behind dark Light-Mode text).

#### `app/src/main/res/layout/item_drive_spinner_selected.xml`
- **What:** Line 57: change `android:tint="@color/selector_tv_icon_tint_yellow"` to `app:tint="@color/selector_tv_icon_tint_yellow"` for consistent tinting.

#### `app/src/main/res/drawable/bg_tv_glass_card.xml`
- **What:** Line 6: replace hardcoded `<solid android:color="#F81A1D27" />` with theme-aware `@color/dialog_glass_bg` (or `@color/tv_glass_white_10`) so `dialog_duplicate_file_actions_tv.xml` text is readable in Light Mode.

#### `app/src/main/res/layout/dialog_analyzer_delete_confirm_tv.xml`
- **What:** Lines 62, 66, 75: replace hardcoded `@android:color/white` text/icon tint on the danger button (`@drawable/selector_tv_button_danger`) with `@color/tv_button_text_selector` / `@color/selector_tv_icon_tint_yellow` so unfocused Light Mode buttons are readable.

#### `app/src/main/res/layout/dialog_duplicate_file_actions_tv.xml`
- **What:** Lines 186, 188: replace hardcoded `@android:color/white` on the danger button with `@color/tv_button_text_selector`.

#### `app/src/main/res/layout/sheet_duplicate_safety_tv.xml`
- **What:** Lines 61, 65: replace hardcoded `@android:color/white` on the danger button with `@color/tv_button_text_selector`.

#### `app/src/main/res/layout/item_analyzer_duplicate_group.xml` & `item_analyzer_duplicate_group_tv.xml`
- **What:** Replace hardcoded `#FFFFA726` tint/textColor (mobile lines 148, 157; TV line 144) with `?attr/ufmRiskModerate` (or day/night warning color resource) for legible contrast on Light Mode cards.

#### `app/src/main/res/layout/item_analyzer_duplicate_file.xml` & `item_analyzer_duplicate_file_tv.xml`
- **What:** Replace hardcoded `#FFA726` textColor (mobile line 119; TV line 135) with `?attr/ufmRiskModerate` (or day/night warning color resource).

#### `app/src/main/res/layout/item_analyzer_incomplete_file.xml` & `item_analyzer_incomplete_file_tv.xml`
- **What:** Replace hardcoded `#FFA726` textColor (mobile line 101; TV line 94) with `?attr/ufmRiskModerate` (or day/night warning color resource).

---

### Area 3 — Custom Minimum Size Units (KB / MB / GB)

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/DuplicateCleanerUiHelper.kt`
- **What:**
  1. Update `SizeUnit` enum (lines 54–58) to `KB(1024L)`, `MB(1024L * 1024L)`, `GB(1024L * 1024L * 1024L)`.
  2. Replace `Formatter.formatShortFileSize()` (base-1000 on API 26+) in `btnCustom?.text` formatting (lines 94–99) with a pure-Kotlin base-1024 formatter helper (`B` / `KB` / `MB` / `GB`) so `0.5 MB` displays as `>= 512 KB`.
  3. Update `showCustomSizeDialog(...)` (lines 250–294):
     - TV branch: bind `btnUnitKb`, `btnUnitMb`, `btnUnitGb`, with `selectedUnit = SizeUnit.MB` initially selected.
     - Mobile branch: spinner items `[KB, MB, GB]`, `onItemSelected` mapping `0 -> KB, 1 -> MB, 2 -> GB`, and call `spinner?.setSelection(1)` so `MB` stays the default.
  4. Update danger button text color at lines 173–174: replace `btn.setTextColor(Color.WHITE)` with `ContextCompat.getColorStateList(ctx, R.color.tv_button_text_selector)`.

#### `app/src/main/res/layout/dialog_duplicate_custom_size_tv.xml`
- **What:** Update the 3 equal-weight `MaterialButton`s (lines 47–86) from `btnUnitMb` / `btnUnitGb` / `btnUnitTb` to `btnUnitKb` / `btnUnitMb` / `btnUnitGb` referencing `@string/dup_custom_size_unit_kb`, `@string/dup_custom_size_unit_mb`, and `@string/dup_custom_size_unit_gb`. Adjust `layout_marginEnd="8dp"` on the first two buttons only.

#### `app/src/main/res/values/strings.xml`
- **What:**
  - Add `<string name="dup_custom_size_unit_kb">KB</string>` near line 7415.
  - Remove `<string name="dup_custom_size_unit_tb">TB</string>` (line 7417).
  - Add any needed Undo snackbar restore failure string if existing strings (`recycle_bin_restored_count`, `recycle_bin_restored_partial`) don't cover it.

#### `app/src/main/res/values-*/strings.xml` (18 locale files)
- **What:** Remove `<string name="dup_custom_size_unit_tb">` from all 18 non-English locale files (`ar`, `de`, `es`, `fr`, `hi`, `id`, `in`, `it`, `ja`, `ko`, `nl`, `pl`, `pt`, `ru`, `sv`, `tr`, `uk`, `zh`) per `.agents/AGENTS.md`.

#### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/DuplicateEnhancementsTest.kt`
- **What:** Update lines 85 and 91 to test `SizeUnit.KB` (e.g., `"500"`, `SizeUnit.KB` → `500L * 1024L`) and overflow with `SizeUnit.GB` instead of `SizeUnit.TB`.

## Data Model
- `RecycleBinDao.insert(entity: RecycleBinEntity): Long` (was `Unit`). No Room schema/table migration needed.
- `DeleteExecutionSummary(val movedToTrashCount: Int, val permanentlyDeletedCount: Int, val failedCount: Int, val movedTrashIds: List<Long> = emptyList())`.
- `DuplicateCleanerUiHelper.SizeUnit`: `KB(1024L)`, `MB(1024L * 1024L)`, `GB(1024L * 1024L * 1024L)`.

## Dependencies
- No new third-party dependencies required.

## Test Plan
- **Unit tests:** Run `./gradlew :app:testDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.DuplicateEnhancementsTest"` (verify `KB`, `MB`, `GB` decimal/integer parsing, invalid/zero rejection, overflow rejection).
- **Build verification:** Compile debug APKs/tests for relevant flavours to ensure zero missing `R.id.btnUnitTb` / `R.string.dup_custom_size_unit_tb` references.
- **Manual verification (Mobile Light Mode & Dark Mode):**
  1. Delete single and multiple items to Recycle Bin in Standalone `FileBrowserActivity`, `NetworkBrowserActivity`, `TabbedBrowserActivity`, `TwinWindowActivity`, and `StorageAnalyzerActivity` — confirm Undo snackbar appears, restores all items to their original path, and refreshes the listing.
  2. Perform a permanent delete — confirm Undo snackbar does NOT appear.
  3. Trigger a second delete while the first Undo snackbar is visible — confirm the banner updates to the latest delete batch.
  4. Open **Storage Analyzer** in Light Mode — tap/open the `"Internal Storage"` dropdown, verify light popup surface with readable dark text. Inspect all tabs, chips, duplicate groups/files, incomplete files, and dialogs.
  5. Switch to Dark Mode and AMOLED Mode — confirm zero visual regressions.
  6. Open **Custom Minimum Size** dialog in Storage Analyzer Duplicates tab (and `FolderDuplicateFinderActivity`) — confirm units are `KB`, `MB`, `GB` (no `TB`), default is `MB`, and entering e.g. `250 KB` or `1.5 MB` filters accurately.
- **Manual verification (Android TV):**
  1. Verify Undo snackbar action button is reachable with D-pad and shows standard yellow focus fill with dark text.
  2. Verify `dialog_duplicate_custom_size_tv.xml` shows `KB` / `MB` / `GB` with clear Focused (yellow), Selected-Unfocused (accent tint + border), and Unfocused (frosted glass + readable text) states.
  3. Verify `dialog_duplicate_file_actions_tv.xml`, `dialog_analyzer_delete_confirm_tv.xml`, and `sheet_duplicate_safety_tv.xml` are readable in both Light and Dark modes.

## Risks & Mitigations
- **Undo after deleting a folder whose delete rules were cleared:** `DeleteFlowDialogHelper` calls `FolderDeleteRulesManager.onFolderDeleted(...)` when trashing a folder. Mitigation: note this edge case in `/clarify` or capture rules if needed; basic file/folder restore still works cleanly.
- **Conflict handling on `restoreLocal`:** `RecycleBinManager.restoreLocal` currently uses `ConflictAction.OVERWRITE` / `overwrite = true`. Mitigation: check during `/clarify` whether Undo should skip/warn on conflict instead of overwriting a newly created file at the original path.
- **Snackbar hidden behind completion dialog in Storage Analyzer:** Mitigation: show the Undo snackbar on the activity root *after* or outside the modal completion dialog so it stays visible and interactive.
- **SI vs binary chip label (`>= 524 kB` for `0.5 MB`):** Existing `Formatter.formatShortFileSize` uses base-1000 on Android API 26+. Mitigation: keep scope focused unless the user wants binary `KiB`/`MiB` or custom formatting.
- **Android TV Snackbar focusability:** Material `Snackbar` action buttons aren't always auto-focused by D-pad without explicit setup. Mitigation: explicitly configure `isFocusable = true`, focus highlight drawable (respecting `ColorblindPalette`), and verify on TV emulator/device.
