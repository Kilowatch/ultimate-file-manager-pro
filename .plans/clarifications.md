# Clarifications: Notification Badges for Favorite Folders (Issue #107)

## Status
Answers received — ready for `/tasks` (plan.md updated to incorporate all answers).

## Questions and Answers

### Background Monitoring & Scheduling
**Q1.** For folders with background monitoring enabled, how should background checks run?
**A:** User-selectable interval (`15 min` / `30 min` / `1 hour`) in Manage Favorites / Settings.

### Data & Change Detection
**Q2.** How should UFM determine which files in a monitored folder are "new"?
**A:** Snapshot of seen direct-child file names/IDs (detects copied files with old timestamps and accurately updates if an unseen file is deleted).

### Home Screen Shortcuts
**Q3.** How should the badge be rendered on Android device Home Screen pinned favorite shortcuts?
**A:** Redraw the pinned shortcut icon with a numeric badge overlay via `ShortcutManagerCompat.updateShortcuts()` (plus launcher notification badge when notifications are enabled).

### Notifications
**Q4.** When multiple background-monitored folders have new files, how should Android status-bar notifications be structured?
**A:** Individual notification per monitored folder (grouped under a UFM summary) so tapping each opens that exact folder.

### Access / Monetization
**Q5.** Should Favorite Folder Notification Badges be available to all users or gated behind Pro?
**A:** Available to all users (Free and Pro).

## Spec / Plan Impact
- **Q1 (User-selectable interval: 15 min / 30 min / 1 hour):** Extends `FR-03`, `FR-08`, and `FR-16` in `.plans/spec.md` with a user-configurable background check interval preference (default `15 min`, backed up in `ufm_favorites_prefs` via `SettingsBackupManager`). Reflected directly in `.plans/plan.md`.
- **Q2–Q5:** Align directly with `.plans/spec.md` and are fully incorporated into `.plans/plan.md` without requiring any breaking spec changes.

## Confirmed — Ready for /tasks
All clarification questions have been answered and incorporated into `.plans/plan.md`. No open questions remain.
