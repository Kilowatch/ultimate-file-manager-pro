# Clarifications: Tools Hub & Tool Suite Fixes

## Status
Answers received — ready for /tasks

## Questions and Answers

### Data and State
**Q1.** When a user has previously chosen a custom Save Location and later opens another tool with a local file, which default should win?
**A:** Remembered last-chosen folder takes priority across tools until changed; if never set or unavailable (deleted, unmounted, or share removed), default to the source file's parent folder (and then `Downloads/UFM Tools` as final fallback).

### Business Logic and Edge Cases
**Q2.** In multi-file tools (PDF Merge, Images to PDF, Collage, Video/Audio Join), when tapping "Add Files" again, should newly picked files append or replace?
**A:** Append newly picked files to the existing list, deduplicating identical paths and respecting per-tool maximum limits (e.g., max 9 photos for Photo Collage).

### Error Handling and Loading States
**Q3.** If uploading a completed tool output to a network/cloud Save Location fails (offline/timeout/auth), how should the tool handle the finished output?
**A:** Save a fallback copy to `Downloads/UFM Tools` (with collision-safe naming and MediaScanner notification) and display an error message informing the user that the remote upload failed and where the local fallback copy was saved, so long processing work is never lost.

### Navigation and Entry Points
**Q4.** For Image Compress, EXIF Cleaner, and GIF Creator when opened from Tools Hub with no preselected files, should they still auto-launch the internal UFM file picker?
**A:** Keep auto-launching UFM's internal multi-file picker immediately when opened with no preselected files, and finish cleanly if the user cancels without picking any files.

### Main Menu & Migration
**Q5.** For existing users updating the app, how should the Tools tile move from Storage to Utilities handle saved Main Menu category overrides?
**A:** Only change `defaultCategoryForTile()` so Tools moves to Utilities automatically for every user who did not manually drag it to another category, while preserving explicit user-customized placements.

## Spec / Plan Impact
- **No breaking changes to `spec.md` or `plan.md`.**
- **Minor refinement for `/tasks` & `/implement` (Q3):** `ToolFileStagingHelper.publishOutputFiles()` will save a local fallback copy to `Downloads/UFM Tools` on network/cloud upload failure and return both the fallback path and the upload error message so the calling tool can inform the user.
- **Minor refinement for `/tasks` & `/implement` (Q2):** Multi-file tool activities will pass remaining capacity as `maxCount` (e.g., `9 - selectedPaths.size` for Photo Collage) and append deduplicated paths on picker return.

## Confirmed — Ready for /tasks
All 5 questions are answered and confirmed. No blocking spec or plan revisions are required. Ready to proceed to `/tasks`.
