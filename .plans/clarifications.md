# Clarifications: Hide Image Editing Controls Outside Editing Mode (Issue #76)

## Status
Answers received — ready for /tasks

## Questions and Answers

### Navigation and Entry Points
**Q1.** There is currently no 'Edit' mode toggle in `ImageViewerActivity`. How should the user enter (and exit) editing mode?
**A:** Add an Edit toggle button in the bottom action bar (and TV control bar) visible for non-GIF images; tapping it enters/exits editing mode.

**Q3.** What should the system Back button / header Back button do when the user is in editing mode?
**A:** Pressing Back in editing mode exits editing mode back to viewer mode (prompting Save/Discard if there are unsaved edits, and clearing/returning to viewer mode on Discard).

### UI and Layout
**Q2.** Should Rotate Left and Rotate Right remain visible in viewer mode, or only appear in editing mode?
**A:** Keep Rotate Left / Rotate Right visible in viewer mode as standard viewer controls; hide only Draw, Crop, Text, and Save until editing mode is active.

### Business Logic and Edge Cases
**Q4.** After the user taps Save and saves the edited image (without closing the viewer), should the screen return to viewer mode or stay in editing mode?
**A:** Return to viewer mode (hide Draw, Crop, Text, and Save; clear active overlay mode) after a successful save.

## Spec / Plan Impact
- **spec.md:** All four answers align directly with `FR-02`, `FR-03`, `FR-04`, and the Edge Cases already documented in `.plans/spec.md`. No changes to `spec.md` are required.
- **plan.md:** No `plan.md` exists yet for this specification. These confirmed decisions (Edit toggle button in mobile/TV bottom bars, Rotate kept in viewer mode, Back exits editing mode to viewer mode, successful Save returns to viewer mode) will govern `/plan` and `/tasks`.

## Confirmed — Ready for /tasks
All questions are answered and no spec changes are outstanding. Ready to proceed with `/tasks` (or `/plan` first if desired).
