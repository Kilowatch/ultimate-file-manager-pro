# Clarifications: Fix Favorite Folder Notification Badge Display, Pinned Shortcut Sync & Background Setup Diagnostics (Issue #109)

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** When should the "Check now" and "Setup & Diagnostics" card be visible in Manage Favorites?
**A:** Show the card whenever at least 1 favorite has **Notify on new files** enabled (showing the background interval spinner subsection only when **Background monitoring** is also enabled).

**Q3.** On Custom Canvas, if a standalone Pinned Folder card points to the same path as a monitored Favorite folder, should it also show the notification badge?
**A:** Yes — show the badge on both Custom Canvas Favorite/Custom Tile cards (`MAIN_MENU_TILE`) and matching Pinned Folder cards (`PINNED_FOLDER`).

### Business Logic and Edge Cases
**Q2.** How should the "Refresh Shortcut" button behave if the launcher rate-limits or ignores the dynamic icon update?
**A:** Push `ShortcutManagerCompat.updateShortcuts()` immediately; show a confirmation toast (with a brief MIUI/Widget note on Xiaomi devices), and if the update is rate-limited or rejected (`false`), offer a one-tap **"Re-pin Shortcut"** fallback (plus mention the UFM Favorites Widget).

**Q4.** When the user taps "Check now" in Manage Favorites, should it also post an Android status-bar notification if new files are found?
**A:** Update in-app badges, widgets, and pinned shortcuts and show a summary toast only (`postNotifications = false`) — no redundant Android status-bar notification while the user is actively inside UFM.

## Spec / Plan Impact
- All 4 confirmed answers align directly with `.plans/spec.md` and `.plans/plan.md` with no breaking changes required.
- Note for `/tasks` & `/implement`: Ensure `FavoriteDialogHelper`'s **Refresh Shortcut** flow handles `ShortcutRefreshResult.RATE_LIMITED` / `FAILED` by offering a one-tap **Re-pin Shortcut** confirmation dialog (`UFMStandard` glass dialog or direct re-pin action) and shows the MIUI/Widget note on Xiaomi devices.

## Confirmed — Ready for /tasks
All questions have been answered and no spec or plan changes are outstanding. Ready to proceed to `/tasks`.
