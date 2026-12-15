# Clarifications: Duplicate Finder & Storage Analyzer Enhancements (Issue #81)

## Status
Answers received — ready for /tasks

## Questions and Answers

### Data and State
**Q1.** What should the default detection method be, and should the selected method and inline size filter persist across sessions?
**A:** Default to **Size + Name (Fast)**; remember the last selected detection method and inline minimum size filter in `SharedPreferences` across sessions.

### UI and Layout
**Q2.** How should users trigger File Details & Actions from a duplicate file row without conflicting with checkbox selection?
**A:** Use a **dedicated Info/Actions icon button** on each file row (and **long-press** on the row) to open File Details & Actions, while normal row tap continues toggling the selection checkbox.

### Business Logic and Edge Cases
**Q3.** Should the Custom minimum size filter dialog accept decimal values (e.g., 1.5 MB) or integers only?
**A:** **Allow decimals** (e.g., `1.5 MB`, `0.5 GB`) with inline validation rejecting empty, `<= 0`, or overflow (`> Long.MAX_VALUE` bytes) values.

### Navigation and Entry Points
**Q4.** What should the manual Refresh / Re-index button in Storage Analyzer do?
**A:** Trigger a **fresh filesystem re-index** of the current storage volume, then refresh all Storage Analyzer tabs upon completion; **disable / show active progress** on the button while a re-index is running to prevent concurrent scans.

### Business Logic and Edge Cases
**Q5.** For Perceptual Similarity (Images), should the similarity threshold be fixed or user-configurable?
**A:** Use a **fixed sensible similarity threshold** (e.g., ~88% perceptual hash match) with a cancellable progress dialog — no extra threshold selector UI.

## Spec / Plan Impact
- **Spec (`spec.md`):** No contradictions or breaking changes. The answers concretize default values, persistence, row-tap vs. info-button interaction, decimal validation in the Custom size dialog, full filesystem re-index behavior, and fixed perceptual similarity threshold.
- **Plan (`plan.md`):** Not yet created (`plan.md` does not exist yet; these clarifications will directly inform `/plan` and `/tasks`).

## Confirmed — Ready for /tasks
All clarification questions are answered and no spec updates are required.
