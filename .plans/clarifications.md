# Clarifications: Per-Folder Deletion Rules

## Status
Answers received — ready for /plan (then /tasks)

## Questions and Answers

### Navigation and Entry Points
**Q1.** Where should Folder Delete Rules be accessible from?
**A:** Settings card directly below Recycle Bin (showing count of configured rules in the subtitle) **plus** a shortcut inside the Recycle Bin screen itself.

**Q2.** What should the default Toolbar / Quick Action visibility be for Delete Rules?
**A:** Enabled by default in the selection Tools menu / toolbar and available to add to the Floating Quick Action Bar, while keeping the 5 default Quick Bar slots (`Copy`, `Move`, `Delete`, `Rename`, `More`) unchanged.

### UI and Layout
**Q3.** Should folders with an explicit Delete Rule show a badge while browsing?
**A:** No — keep the folder list/grid clean and rely on the Delete confirmation dialog and the Settings manager to communicate active rules.

**Q4.** What should happen to Edit Mode after the Delete Rules prompt(s)?
**A:** Automatically exit Edit Mode (clear selection) after completing the prompt(s); stay in Edit Mode with the selection intact if the user cancels.

**Q5.** How should the Delete Rules icon be handled?
**A:** Create a new vector icon and register it across the full Icon Customization system (customizable and exportable in icon packs).

### Business Logic and Edge Cases
**Q6.** Should utility deletion tools (Storage Analyzer, Duplicate Finder, Large Files Finder, Empty Folder Cleaner) also honor per-folder rules?
**A:** Yes — all deletion tools across the app that currently honor Recycle Bin must also honor per-folder deletion rules.

**Q7.** What should happen to a folder's Delete Rule if the folder is renamed, moved, or deleted inside UFM?
**A:** Automatically update the stored rule path (and descendant rules) on in-app rename/move, and automatically remove the stored rule (and descendant rules) whenever the folder is deleted inside UFM (whether permanently deleted or moved to Recycle Bin) so the Settings list never shows unavailable folders. External changes outside UFM remain safely ignored and removable in Settings.

**Q8.** When only folder(s) are selected and the user taps Delete, should there be an optional prompt to choose between deleting the folder(s) vs. deleting only the contents?
**A:** Yes — gated behind a new Settings toggle (**disabled by default**). When enabled and only folders are selected, Delete prompts the user to choose **Delete folder(s) & contents** (deletes the folder and removes its attached rule) or **Delete contents only** (empties the folder using that folder's own Delete Rule while keeping the folder and its rule intact).

## Spec / Plan Impact
All confirmed answers (Q1–Q8) have been synced into `.plans/spec.md`. No contradictions remain; `.plans/plan.md` does not yet exist for this feature.

## Confirmed — Ready for Next Phase
All 7 clarification questions are answered and recorded. `.plans/plan.md` does not yet exist for this feature, so proceed to `/plan` next (followed by `/tasks`).
