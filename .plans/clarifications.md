# Clarifications: Favorite Home Screen, Main Menu Visibility & Breadcrumb Fix (Issue #82)

## Status
Answers received — ready for /tasks (and /plan)

## Questions and Answers

### UI and Layout / Manage Favorites
**Q1.** In Manage Favorites (Settings), how should the user change a favorite's destination state (e.g. from Favorite only to UFM Main Menu or Both)?
**A:** Tapping a favorite row (or an Edit action) opens a destination picker dialog with the 4 options (**Favorite only (None)**, **UFM Main Menu**, **Device Home Screen**, **Both**).

### Navigation and Entry Points / Browser Re-Favoriting
**Q2.** When the user selects an item in the browser that is ALREADY favorited and taps the Favorite action, what should happen?
**A:** Keep the current toggle-off / unfavorite behavior (or confirm removal) when already favorited; users use Manage Favorites in Settings to edit the destination state.

### Data and State / Widget & Migration
**Q3.** Should the home-screen Favorites Widget include "Favorite only (None)" items, and should pre-existing favorites default to "UFM Main Menu" (or "Both" if pinned)?
**A:** Show ALL saved favorites in the Favorites Widget (including **Favorite only (None)**), and ensure full backward compatibility for upgrading users: pre-existing favorites saved without the new Main Menu visibility field default to **UFM Main Menu** (or **Both** if already pinned to Device Home Screen) so no tiles or shortcuts disappear, and older settings backups import cleanly without bumping the backup version.

### Business Logic and Edge Cases / Breadcrumb Scope
**Q4.** For the duplicated folder name in the breadcrumb trail (e.g. `Home / Apps / Apps`), should the fix cover all favorite folder shortcuts?
**A:** Fix the breadcrumb trail for ALL Main Menu favorite folder shortcuts (both Local storage and Network/Cloud shares) AND Device Home Screen shortcuts.

## Spec / Plan Impact
- **spec.md:** All four answers align with and clarify the existing requirements in `spec.md` (FR-01 through FR-08); no contradictory changes are needed.
- **plan.md:** Not yet created for this feature — run `/plan` (or proceed to `/tasks`) with these confirmed decisions as authoritative context.

## Confirmed — Ready for /tasks
All clarification questions have been answered and recorded. No spec changes are outstanding.
