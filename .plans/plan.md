# Implementation Plan: Recycle Bin Multi-Selection Delete & Restore Fix (Issue #83)

## Goals
Resolve [Issue #83](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/83) as specified in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md) across **Mobile** and **Android TV** and all store flavours (**Google**, **Amazon**, **FOSS / F-Droid**):
1. Ensure selecting $N$ files in the Recycle Bin (via row tap, icon tap, or checkbox tap) accurately tracks all $N$ IDs in selection state.
2. Ensure **Delete Permanently** displays the exact selected count $N$ in the confirmation dialog and permanently deletes all $N$ items upon confirmation (or preserves all $N$ selections on cancel).
3. Ensure **Restore** restores all $N$ selected items reliably.
4. Track per-item results for batch **Delete Permanently** and **Restore** so partial failures remove succeeded items, keep only failed items selected, and display a `Snackbar` with succeeded and failed counts.
5. Fix the non-blocking offline-share check in `deleteSelectedPermanently()` so offline network shares block the batch before the confirmation dialog is shown while preserving selection.
6. Audit and fix Android TV focus/selected/unfocused contrast gaps in `activity_recycle_bin_tv.xml` and `item_recycle_bin_tv.xml`.

## Architecture Overview
The Recycle Bin UI follows a single-Activity (`RecycleBinActivity`), dual-layout (`activity_recycle_bin.xml` / `activity_recycle_bin_tv.xml`), `ListAdapter` (`RecycleBinAdapter`), and singleton repository/manager (`RecycleBinManager` + `RecycleBinDao`) architecture:
- **Selection State:** `RecycleBinAdapter` owns `selectedIds: MutableSet<Long>` and `selectionMode: Boolean`. Making `checkSelect` non-clickable/non-focusable in `item_recycle_bin.xml` (matching `item_recycle_bin_tv.xml`) and defensively in `RecycleBinAdapter.bind()` ensures every tap on a row or its checkbox routes through `itemView.setOnClickListener` -> `toggleSelection(entity.id)`. Adding `setSelectedIds(ids: Collection<Long>)` and fixing `pruneSelection()`'s `notifyDataSetChanged()` keeps the adapter, selection bar, and TV `state_selected` visuals synchronized.
- **Batch Operations & Partial Failures:** `RecycleBinManager` gains a pure-Kotlin `BatchOperationResult(succeededIds, failedIds)` return type and `*Detailed` batch methods (`permanentDeleteByIdsDetailed`, `restoreByIdsDetailed`) that catch per-item exceptions individually instead of aborting the whole loop. `RecycleBinActivity` uses these results to either exit selection mode on full success or retain `result.failedIds` in selection mode with a partial-failure `Snackbar`.
- **Offline Share Pre-Check:** `deleteSelectedPermanently()` awaits the `isShareOnline` check inside a single `lifecycleScope.launch` coroutine *before* inflating/showing the confirmation dialog, matching `restoreSelected()`.

## Files to Create
### `app/src/test/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinSelectionAndBatchTest.kt` — Unit tests for selection & batch results
- **What:** Plain JUnit 4 + Robolectric tests covering `RecycleBinAdapter` selection/checkbox behavior, `pruneSelection`, `setSelectedIds`, and `BatchOperationResult` partial-failure tracking.
- **Key details:** Verifies that tapping `checkSelect` on `item_recycle_bin.xml` does not desync `selectedIds`, selecting 3 items yields `getSelectedCount() == 3`, and partial failures retain only failed IDs.

## Files to Modify
### `app/src/main/res/layout/item_recycle_bin.xml` — Fix checkbox click interception
- **What:** Add `android:clickable="false"` and `android:focusable="false"` to `checkSelect` (`AppCompatCheckBox`, lines 74–79), matching `item_recycle_bin_tv.xml` (lines 72–73).
- **Key details:** Prevents `AppCompatCheckBox` from consuming taps and toggling its visual state without updating `RecycleBinAdapter.selectedIds`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinAdapter.kt` — Synchronize selection, checkbox, TV selected state, and pruning
- **What:**
  1. In `bind()` (lines 320–325): defensively ensure `checkSelect?.isClickable = false` and `checkSelect?.isFocusable = false`; set `itemView.isSelected = selectionMode && selectedIds.contains(entity.id)` so TV `selector_tv_list_item.xml` displays the unfocused selected accent border/surface.
  2. Add `fun setSelectedIds(ids: Collection<Long>)` to replace `selectedIds` with failed IDs after a partial failure, update `selectionMode = selectedIds.isNotEmpty()`, call `notifyDataSetChanged()`, and invoke `onSelectionChanged()`.
  3. In `pruneSelection()` (lines 89–100): when `selectedIds.size != before` (including when `selectedIds` becomes empty and `selectionMode` becomes `false`), call `notifyDataSetChanged()` so unchanged `ListAdapter` rows hide `checkSelect` and clear `isSelected`.
- **Key details:** Preserves existing `enterSelectionMode`, `exitSelectionMode`, `toggleSelection`, `selectAll`, and `onSelectionChanged` contracts.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinManager.kt` — Per-ID batch results & SAF restore verification
- **What:**
  1. Add pure-Kotlin `data class BatchOperationResult(val succeededIds: List<Long>, val failedIds: List<Long>)` with computed `succeededCount`, `failedCount`, and `totalCount` (no `android.util.Log` in the data class).
  2. Add `suspend fun permanentDeleteByIdsDetailed(ids: List<Long>): BatchOperationResult` and `suspend fun restoreByIdsDetailed(ids: List<Long>): BatchOperationResult` (lines 380–404). Wrap each per-item call in `try { ... } catch (_: Exception) { false }` so one failure does not abort remaining items, and record each `id` in `succeededIds` or `failedIds`. Keep `permanentDeleteByIds` and `restoreByIds` delegating to `*Detailed(...).succeededCount` for backwards compatibility.
  3. In `restoreLocal()` (lines 272, 279): check the boolean result of `copyLocalToLocalAtomic` and `delete()` for SAF destinations instead of unconditionally returning `true`.
- **Key details:** Enables `RecycleBinActivity` to know exactly which IDs succeeded and which failed.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinActivity.kt` — Awaited offline check & partial failure UX
- **What:**
  1. In `deleteSelectedPermanently()` (lines 403–451): move the dialog creation/presentation *after* the awaited `withContext(Dispatchers.IO)` offline-share check inside `lifecycleScope.launch` (with `progressBar` visibility toggled cleanly), so offline shares block deletion before the confirmation dialog appears and preserve selection.
  2. Update `deleteSelectedPermanently()` confirmation action (lines 434–443) to call `RecycleBinManager.permanentDeleteByIdsDetailed(ids)`:
     - If `result.failedIds.isEmpty()`: `adapter.exitSelectionMode()` and show `recycle_bin_deleted_count`.
     - If `result.failedIds.isNotEmpty()`: `adapter.setSelectedIds(result.failedIds)` and show `Snackbar` with `recycle_bin_deleted_partial` (`result.succeededCount`, `result.totalCount`, `result.failedCount`).
  3. Update `restoreSelected()` (lines 381–401) to call `RecycleBinManager.restoreByIdsDetailed(ids)` with the same full-success vs. partial-failure handling (`recycle_bin_restored_count` vs. `recycle_bin_restored_partial`).
- **Key details:** Cancelling the confirmation dialog leaves `selectedIds` untouched.

### `app/src/main/res/layout/activity_recycle_bin_tv.xml` — Fix TV header icon focus tint
- **What:** Change `app:tint="@color/tv_text_primary"` to `app:tint="@color/tv_button_text_selector"` on `btnClearAll` (line 63), `btnDeleteRules` (line 75), and `btnSettings` (line 87).
- **Key details:** Ensures icons on `selector_tv_icon_btn` switch to dark (`?attr/ufmFocusFillText`) on the yellow focus background instead of white-on-yellow, matching `btnBack` and `btnCloseSelection`.

### `app/src/main/res/layout/item_recycle_bin_tv.xml` — TV checkbox focus contrast
- **What:** Add `android:duplicateParentState="true"` on `checkSelect` (lines 66–74) and use a color state list (`@color/selector_tv_checkbox_tint` or `@color/tv_button_text_selector` / `?attr/ufmFocusFillText` on focus, `?attr/ufmFocusAccent` otherwise) so the checkbox remains clearly visible against the yellow `?attr/ufmFocusFill` row highlight.
- **Key details:** Preserves `android:clickable="false"` and `android:focusable="false"`.

### `app/src/main/res/values/strings.xml` — Partial failure Snackbar strings
- **What:** Add:
  - `recycle_bin_deleted_partial`: `"%1$d of %2$d file(s) permanently deleted (%3$d failed)"`
  - `recycle_bin_restored_partial`: `"%1$d of %2$d file(s) restored (%3$d failed)"`
- **Key details:** No existing English strings are modified (so no non-English key deletions are needed); run `python -u translate_strings.py verify` after adding.

## Data Model
```kotlin
data class BatchOperationResult(
    val succeededIds: List<Long>,
    val failedIds: List<Long>
) {
    val succeededCount: Int get() = succeededIds.size
    val failedCount: Int get() = failedIds.size
    val totalCount: Int get() = succeededIds.size + failedIds.size
}
```
No Room database schema (`RecycleBinEntity`, `RecycleBinDao`, `RecycleBinDatabase`) or `SharedPreferences` changes are required.

## Dependencies
- No new third-party dependencies. Uses existing `junit`, `org.robolectric:robolectric:4.12.1`, and `androidx.test:core:1.6.1` in `app/build.gradle.kts`.

## Test Plan
- **Automated Unit & Robolectric Tests:**
  - `RecycleBinSelectionAndBatchTest`:
    - Inflate `item_recycle_bin.xml` and verify `checkSelect` has `isClickable == false` and `isFocusable == false`.
    - Test `RecycleBinAdapter` multi-selection across 3 items: `enterSelectionMode`, `toggleSelection`, `getSelectedCount() == 3`, `getSelectedIds()`, `setSelectedIds(failedIds)`, and `pruneSelection()` clearing `selectionMode` when empty.
    - Test `BatchOperationResult` counts (`succeededCount`, `failedCount`, `totalCount`) and partial-failure retention.
  - Run existing `FolderDeleteRuleResolverTest` and new tests via `./gradlew testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.recycle.*"`.
- **Build & String Verification:**
  - Run `python -u translate_strings.py verify` for new English strings.
  - Compile Mobile/TV and FOSS flavours (`assembleGoogleDebug`, `assembleFossDebug`).
- **Manual Verification (Mobile & Android TV):**
  - Select 3 files in Recycle Bin (including tapping checkboxes directly) -> tap **Delete Permanently** -> verify dialog says `"3 file(s) will be permanently deleted. This cannot be undone."` -> tap **Cancel** (all 3 remain selected) -> tap **Delete Permanently** -> tap **Delete Forever** -> verify all 3 are deleted and header count/size updates to 0.
  - Select 3 files -> tap **Restore** -> verify all 3 are restored.
  - On Android TV, verify D-pad focus on header icons (`btnClearAll`, `btnDeleteRules`, `btnSettings`), list items (`item_recycle_bin_tv`), selection bar buttons, and delete confirmation dialog buttons.

## Risks & Mitigations
- **Risk:** `ListAdapter.submitList` async diffing could race with `setSelectedIds` if Room `Flow` emits while `notifyDataSetChanged()` runs.
  - **Mitigation:** Call `adapter.setSelectedIds(result.failedIds)` on `Dispatchers.Main` after `withContext(Dispatchers.IO)` completes; `pruneSelection()` on subsequent Room emissions will naturally retain `failedIds` that still exist in the DB.
- **Risk:** Missing `android:buttonTint` state list in `item_recycle_bin_tv.xml` on older API levels.
  - **Mitigation:** Use a standard `res/color/` selector referencing `?attr/ufmFocusFillText` on `state_focused="true"` and `?attr/ufmFocusAccent` as default, which AppCompat/Material `AppCompatCheckBox` supports across all minSdk levels.
