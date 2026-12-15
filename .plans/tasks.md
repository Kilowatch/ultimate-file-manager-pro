# Task List: Recycle Bin Multi-Selection Delete & Restore Fix (Issue #83)

## Setup
- [x] [T001] Add `recycle_bin_deleted_partial` and `recycle_bin_restored_partial` string resources to `app/src/main/res/values/strings.xml` — needed by `RecycleBinActivity` for partial failure Snackbars.
- [x] [T002] Check all flavour source sets (`app/src/*/res/`, especially `app/src/foss/res/` and `app/src/tv/res/`) for any overrides of `item_recycle_bin.xml`, `item_recycle_bin_tv.xml`, `activity_recycle_bin_tv.xml`, or `recycle_bin_*` strings before modifying `main/res/`.

## Foundation
- [x] [T003] [P] Add pure-Kotlin `BatchOperationResult` data class and `permanentDeleteByIdsDetailed` / `restoreByIdsDetailed` methods in `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinManager.kt` — per-item try/catch tracking `succeededIds` and `failedIds` (plus SAF `restoreLocal` return-value verification); keep `permanentDeleteByIds` / `restoreByIds` delegating for backwards compatibility.
- [x] [T004] [P] Add `android:clickable="false"` and `android:focusable="false"` to `checkSelect` in `app/src/main/res/layout/item_recycle_bin.xml` — stops `AppCompatCheckBox` from consuming taps without updating `RecycleBinAdapter.selectedIds`.

## Feature Implementation
- [x] [T005] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinAdapter.kt` — set `checkSelect?.isClickable = false` and `checkSelect?.isFocusable = false` in `bind()`, set `itemView.isSelected = selectionMode && selectedIds.contains(entity.id)` for TV unfocused selection highlights, add `setSelectedIds(ids: Collection<Long>)` for partial-failure retention, and fix `pruneSelection()` to call `notifyDataSetChanged()` when selection changes or exits.
- [x] [T006] [P] Update `deleteSelectedPermanently()` and `restoreSelected()` in `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinActivity.kt` — await the offline-share check inside `lifecycleScope.launch` before showing the permanent-delete confirmation dialog (preserving selection if offline), and use `permanentDeleteByIdsDetailed` / `restoreByIdsDetailed` to exit selection mode on full success or retain `result.failedIds` with a partial-failure Snackbar.
- [x] [T007] Update `app/src/main/res/layout/activity_recycle_bin_tv.xml` — change `app:tint="@color/tv_text_primary"` to `app:tint="@color/tv_button_text_selector"` on `btnClearAll`, `btnDeleteRules`, and `btnSettings` for focused icon contrast.
- [x] [T008] Create `app/src/main/res/color/selector_tv_checkbox_tint.xml` (using `?attr/ufmFocusFillText` when focused and `?attr/ufmFocusAccent` otherwise) and update `checkSelect` in `app/src/main/res/layout/item_recycle_bin_tv.xml` to set `android:duplicateParentState="true"` and `android:buttonTint="@color/selector_tv_checkbox_tint"`.

## Polish & Testing
- [x] [T009] [P] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinSelectionAndBatchTest.kt` covering `item_recycle_bin.xml` checkbox clickability, `RecycleBinAdapter` multi-select (`enterSelectionMode`, `toggleSelection`, `setSelectedIds`, `pruneSelection`), and `BatchOperationResult` partial-failure tracking; verify the checkbox regression test fails against the unpatched `item_recycle_bin.xml` before confirming green pass.
- [x] [T010] Run unit tests via `./gradlew testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.recycle.*"` and verify all tests pass.
- [x] [T011] Verify debug builds one variant at a time: `./gradlew assembleMobileGoogleDebug`, `./gradlew assembleTvGoogleDebug`, and `./gradlew assembleMobileFossDebug`.
- [x] [T012] Update `CHANGELOG.md` with a single batched `### Fixed` / `### Changed` entry under the current top version header (no version bump).
- [x] [T013] Run `python -u translate_strings.py verify` to sync translations.
