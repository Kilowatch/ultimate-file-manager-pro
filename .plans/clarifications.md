# Clarifications: Granular List Item Metadata Visibility Options (Issue #88)

## Status
Answers received — plan updated; ready for `/tasks`

## Questions and Answers

### Navigation and Entry Points
**Q1.** Which in-browser menu should host the 5 metadata visibility toggles?
**A:** Trigger from the View Mode dialog (opened by the View toggle button), **launching a new dedicated Activity** that shows a **live example preview at the top for both a folder and a file**. Display Settings should open this **same** Activity.

### UI and Layout
**Q2.** Grid item layouts currently hide `txtFileInfo` and `txtFileSize` (`0dp × 0dp` `GONE`). How should Grid views be handled?
**A:** (Recommended) Keep existing behavior — leave Grid views untouched since they currently hide metadata subtitles.

### Business Logic and Edge Cases
**Q3.** When viewing search results or multi-storage lists, should the storage label and relative path remain visible?
**A:** (Recommended) Keep storage labels and search relative paths always visible — the 5 toggles only control item count, size, and last modified.

**Q4.** Network files and Flat View currently use `' • '` while local/network folders use `' · '`. Should we preserve or unify them?
**A:** (Recommended) Preserve existing separators (`·` for local & network folders, `•` for network files and Flat View).

## Spec / Plan Impact
- **`plan.md` (updated):**
  - Replace inline 5-toggle sections in `SettingsActivity` / `activity_settings*.xml` and `dialog_select_view_mode*.xml` with a single new Activity (`ListMetadataSettingsActivity.kt`) with dual layouts (`activity_list_metadata_settings.xml` and `activity_list_metadata_settings_tv.xml`).
  - Include a **live preview card** at the top of the Activity rendering both a sample Folder row and a sample File row using `ListMetadataFormatter`, updating live as any of the 5 toggles is changed.
  - Register `ListMetadataSettingsActivity` in `AndroidManifest.xml`.
  - Both Display Settings (`SettingsActivity`) and the View Mode dialog (`ViewModeManager.showSelectionDialog`) launch `ListMetadataSettingsActivity`. Returning to any browser triggers `onResume()` snapshot check → `notifyDataSetChanged()`.
  - Remove the `onMetadataChanged` callback plumbing from the 9 `showSelectionDialog` call sites (no longer needed because returning from the Activity hits `onResume()`).
- **`spec.md` (minor update recommended):**
  - FR-06 currently implies inline toggles in both Display Settings and the View Options menu; update FR-06 / Success Criteria to reflect a dedicated shared screen with a live Folder + File preview opened from both Display Settings and the View Mode dialog.

## Confirmed — Ready for /tasks
All questions are answered and `plan.md` has been updated to match. Ready for `/tasks`.
