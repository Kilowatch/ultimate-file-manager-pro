# Clarifications: EPUB Reader Scrolling, WebToEpub Compatibility & Reader Polish

## Status
Answers received — ready for /tasks

## Questions and Answers

### TV-Specific Navigation & Focus
**Q1.** On Android TV, what should D-pad Left and Right do while the scrollable reading pane is focused?
**A:** Move focus to the bottom bar (`Left` → `Previous chapter`, `Right` → `Next chapter`) so stray presses never flip chapters accidentally.

**Q2.** On Android TV, where should focus land after switching chapters via Previous/Next vs Table of Contents?
**A:** Focus the reading pane (`scrollContainer`) on book open and Table of Contents selection; keep focus on the `Previous chapter` / `Next chapter` button when clicking them so users can skip multiple chapters rapidly (with D-pad Up returning focus to the reading pane).

### Data and State
**Q3.** Should per-book reading positions be included in Settings Backup/Restore alongside Font Size and Reading Theme?
**A:** Yes — store and back up both Reading Settings (Font Size, Reading Theme) and per-book reading positions together in `epub_reader_prefs`.

### Business Logic and Edge Cases
**Q4.** When a user taps an external `http`/`https` link inside an EPUB chapter (e.g., WebToEpub source URL), how should the reader respond?
**A:** Silently ignore external links (no toast on accidental taps).

## Spec / Plan Impact
All four confirmed answers align directly with `.plans/spec.md` and `.plans/plan.md`. No changes to `spec.md` or `plan.md` are required before proceeding.

## Confirmed — Ready for /tasks
All ambiguities have been resolved and documented. Ready to run `/tasks` to generate the ordered implementation task list.
