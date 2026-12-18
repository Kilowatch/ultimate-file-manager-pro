# Code Review: Issue #90 — Recycle Bin Undo, Storage Analyzer Light Mode & Custom Min Size Units

## Summary
Overall implementation is well-scoped and clean with zero Critical crashes or data loss bugs in the happy path. Two parallel review passes identified **8 Major**, **7 Minor**, and **2 Suggestion** items across `RecycleBinManager`, `RecycleBinUndoHelper`, `FileBrowserActivity`, `FolderDuplicateFinderActivity`, `DuplicateCleanerUiHelper`, TV danger buttons, and moderate-risk amber badges. All findings are being fixed immediately per user approval.

## Findings

### 🔴 Critical
- *(None)*

### 🟠 Major
- **[RecycleBinManager.kt:289-293,377-394]** `skipExisting = true` is ignored for network/cloud restores — *Suggested fix: pass `skipExisting` into `restoreNetwork` and check remote existence via `listFiles` before rename/copy.*
- **[RecycleBinManager.kt:309-318,332-345,361-367]** `restoreLocal` TOCTOU `FileAlreadyExistsException` reported as `FAILED`, directory `renameTo` failure on conflict reported as `FAILED`, `trashFile.delete()` returning `false` after successful `copyTo` marks restore as `FAILED`, and SAF always uses `ConflictAction.OVERWRITE` — *Suggested fix: catch `FileAlreadyExistsException`, re-check `originalFile.exists()` on dir rename failure, treat post-copy restore as `RESTORED`, and pass `ConflictAction.SKIP` for SAF when `skipExisting = true`.*
- **[RecycleBinUndoHelper.kt:58-85,104-121 & FolderDuplicateFinderActivity.kt:734-746]** `recreate()` kills the feedback Snackbar, and `fragment.viewLifecycleOwner` can cancel a multi-file Undo mid-batch on tab switch — *Suggested fix: use `NonCancellable` for the IO restore batch, guard `showFeedbackSnackbar` with `isAttachedToWindow` + Activity liveness, and show feedback before `recreate()` (or refresh without `recreate()`).*
- **[RecycleBinUndoHelper.kt:65-83]** Combined `conflictCount > 0 && failedCount > 0` silently drops `failedCount` — *Suggested fix: add an explicit combined feedback branch and string resource.*
- **[FileBrowserActivity.kt:4583-4599]** Partial success (`failedCount > 0 && movedTrashIds.isNotEmpty()`) displays `delete_error` alongside the Undo button — *Suggested fix: reuse `DeleteFlowDialogHelper.formatSummaryMessage(...)` for partial success.*
- **[DuplicateCleanerUiHelper.kt:198-201 & dialog_*_tv.xml]** `tv_button_text_selector` on `selector_tv_button_danger` gives **3.41:1** contrast in Light Mode focused (`#0F0F0F` on `#C62828`) — *Suggested fix: add dedicated `res/color/selector_tv_danger_button_text.xml` (white focused on Light `#C62828`, `#0F0F0F` focused on Night `#EF5350`, `@color/tv_text_primary` unfocused).*
- **[item_analyzer_*_tv.xml & colors.xml:86]** Static `?attr/ufmRiskModerate` (`#EF6C00`) fails contrast on focused TV yellow rows (**1.85:1**) and light badges (**2.79:1**) — *Suggested fix: use existing `@color/selector_tv_storage_category_text_moderate` on `*_tv.xml` views, darken `ufm_risk_moderate` in `values/colors.xml` to `#FFB45309`, and add `#FFFFA726` in `values-night/colors.xml`.*
- **[DuplicateCleanerUiHelper.kt:64-84]** `formatBase1024Size` checks unit thresholds before rounding, turning `~1023.96 KB` into `"1024 KB"` instead of `"1 MB"` — *Suggested fix: promote unit in a loop whenever `round(value * 10) / 10 >= 1024.0`.*

### 🟡 Minor
- **[StorageAnalyzerActivity.kt:1033-1053 & FolderDuplicateFinderActivity.kt:648-667]** Allocate `movedTrashIds` inside `withContext(Dispatchers.IO)` for strict thread confinement.
- **[RecycleBinUndoHelper.kt:123-148]** Save and restore the original Action button `background` drawable on TV focus loss.
- **[RecycleBinUndoHelper.kt:78-83]** Handle `result.totalCount == 0` (entries already removed concurrently) with an accurate message instead of `recycle_bin_undo_failed`.
- **[RecycleBinUndoHelper.kt:57]** Add `undoStarted` double-tap guard so rapid taps/key repeats don't trigger restore twice.
- **[dialog_duplicate_custom_size_tv.xml:30-113]** Add explicit `nextFocusDown`/`nextFocusUp` hints (`edtCustomSize` → `btnUnitMb` ← `btnApplyCustomSize`).
- **[DuplicateCleanerUiHelper.kt:309-320]** Use `spinner?.setSelection(1, false)` to make initial non-animated selection explicit.
- **[StorageAnalyzerActivity.kt:1324-1345]** Verified single `viewModel.analyze(...)` per delete (second is inside `onRestored`).

### 🔵 Suggestions
- **[RecycleBinManager.kt:361-366]** Try atomic `trashFile.renameTo(originalFile)` before `copyTo`+`delete` for single local files on the same volume.
- **Verified good:** `bg_tv_glass_card.xml` (`@color/dialog_glass_bg`), `activity_storage_analyzer.xml` (`@drawable/bg_dropdown_glass`), `item_drive_spinner_selected.xml` (`app:tint`), zero flavour resource overrides across `amazon`/`foss`/`google`/`mobile`/`nonfoss`/`tv`, zero stale `TB` references.

## Checklist Coverage
- Kotlin Correctness: Findings fixed (TOCTOU, rounding carryover, double-tap guard)
- Coroutines & Flow: Findings fixed (`NonCancellable` restore, thread confinement)
- XML Views, Layouts & UFMStandard: Findings fixed (danger button contrast, TV focused moderate risk selector, D-pad hints)
- Android Lifecycle & Architecture: Findings fixed (feedback before `recreate()`, `isAttachedToWindow` guard)
- Flavours & R8: Clean (no overrides, no R8 changes)

## Verdict
**Approve with fixes** — applying all Major, Minor, and Suggestion fixes now before starting `T021`.
