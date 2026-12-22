# Clarifications: Android TV Media Manager Edit Mode Toolbar Overlap Fix

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** If the search bar is open when entering edit mode on Android TV, how should it behave?
**A:** (Recommended) Keep the search bar visible cleanly below the selection toolbar (no overlap, preserves active filter visibility).

### TV-Specific
**Q2.** How should D-pad focus behave when entering and exiting edit mode on Android TV?
**A:** (Recommended) When entering edit mode from the top header/controls, move focus to Select All (or Close if hidden); when exiting from the selection bar, return focus to the Select Mode button.

## Spec / Plan Impact
No changes to `.plans/spec.md` or `.plans/plan.md` are required. Both answers confirm the exact design documented in `.plans/plan.md` (`barrier_top_bar` keeping `layoutSearchRow` cleanly below `layoutSelectionBar`, and transition-only focus handoff between `headerLayout`/`layoutControls` and `btnSelectAll`/`btnCloseSelection` / `btnSelectMode`).

## Confirmed — Ready for /tasks
All questions are answered and no plan changes are outstanding. Run `/tasks` to proceed.
