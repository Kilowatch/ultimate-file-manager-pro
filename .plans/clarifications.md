# Clarifications: Recycle Bin Multi-Selection Delete & Restore Fix (Issue #83)

## Status
Answers received — ready for /plan and /tasks

## Questions and Answers

### UI and Layout
**Q1.** When in selection mode, how should tapping directly on an item's checkbox behave?
**A:** Tapping the checkbox toggles item selection identically to tapping the row (keeping the visual checkbox state and underlying selection set in sync).

### Error Handling and Loading States
**Q2.** How should partial failures during batch Delete Permanently or Restore be communicated to the user?
**A:** Show a Snackbar with succeeded and failed counts (e.g., `"Deleted 2 of 3 items (1 failed)"` or `"Restored 2 of 3 items (1 failed)"`) and keep only failed items selected in selection mode.

### Business Logic and Edge Cases
**Q3.** If a multi-selection includes an item from an offline network share, how should Delete Permanently / Restore behave?
**A:** Keep current behaviour: block the batch with the offline-share Snackbar before proceeding, preserving the user's current selection.

### TV-Specific
**Q4.** For Android TV, how should we handle the TV layouts (item, action bar, and delete confirmation dialog) in scope?
**A:** Audit and fix any non-compliant focus/unfocused/selected states on the Recycle Bin TV item, action bar, and delete confirmation dialog to ensure full compliance with the Android TV Focus & Button Readability Standard.

## Spec / Plan Impact
- No breaking changes to [spec.md](file:///F:/Share/UFM/.plans/spec.md) are required.
- Answers Q1–Q4 provide concrete implementation details (checkbox-to-selection synchronization, Snackbar partial-failure messaging, offline-share pre-check preservation, and TV layout audit scope) to be carried directly into `/plan` and `/tasks`.
- Note: `.plans/plan.md` currently holds the previous feature's plan (Issue #81), so `/plan` should be run next to generate the implementation plan for Issue #83 before `/tasks`.

## Confirmed — Ready for /tasks
All clarification questions are answered and no `spec.md` changes are outstanding. Proceed with `/plan` (or `/tasks` if skipping `/plan`).
