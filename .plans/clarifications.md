# Clarifications: Recycle Bin Undo, Storage Analyzer Light Mode Fixes & Custom Minimum Size Units (Issue #90)

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Business Logic and Edge Cases
**Q1.** If a new file already exists at the original path when the user taps Undo, how should restore handle it?
**A:** (Recommended) Skip restoring conflicting item(s), keep them in Recycle Bin, and report the conflict in a message.

### UI and Layout
**Q2.** How should the Custom Minimum Size filter chip label format custom sizes?
**A:** (Recommended) Format the chip label with base-1024 units (so `0.5 MB` shows `>= 512 KB`, matching `SizeUnit` math).

### Navigation and Error Handling
**Q3.** After a batch duplicate delete in Storage Analyzer / Folder Duplicate Finder, how should the Undo option appear relative to the completion dialog?
**A:** (Recommended) Show the Undo snackbar immediately after the completion dialog is dismissed (or directly on single deletes with no dialog).

### TV-Specific
**Q4.** How long should the "Moved to Recycle Bin — Undo" snackbar stay visible?
**A:** (Recommended) 5s on Mobile and 8s on Android TV, with a D-pad focusable Undo action button (yellow focus highlight, respecting `ColorblindPalette`).

## Spec / Plan Impact
- **Q1 (Conflict-safe Undo restore):** `spec.md` already requires *"Handle safely without silently overwriting a newly created file at the original path."* `plan.md` should add a non-overwriting guard in `RecycleBinManager` (e.g., `restoreByIdsNoOverwrite` / `overwrite = false` parameter on `restore` / `restoreByIdsDetailed`) so Undo skips conflicting items, leaves them in the Recycle Bin, and reports the conflict count/message.
- **Q2 (Base-1024 chip formatting):** `plan.md` should update `DuplicateCleanerUiHelper.kt` (`btnCustom?.text` formatting at lines 94–99) to use a small pure-Kotlin base-1024 formatter helper (`B` / `KB` / `MB` / `GB`) instead of `Formatter.formatShortFileSize()` (which uses base-1000 on API 26+).
- **Q3 (Completion dialog dismissal timing):** `plan.md` confirms attaching `RecycleBinUndoHelper.showUndoSnackbar(...)` to the completion dialog's dismiss listener in `StorageAnalyzerActivity.kt` and `FolderDuplicateFinderActivity.kt`, and showing it directly on single-file deletes where no modal dialog is shown.
- **Q4 (Snackbar durations):** `RecycleBinUndoHelper.kt` uses `5000` ms on Mobile and `8000` ms on Android TV.

## Confirmed — Ready for /tasks
All 4 clarifying questions are answered. Updating `.plans/plan.md` to reflect these exact decisions; no spec changes required.
