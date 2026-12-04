# Clarifications: Bottom Floating Bar & Edit Mode Action Bar Improvements

## Status
Answers received — ready for `/plan` (and then `/tasks`)

## Questions and Answers

### UI and Layout
**Q1.** Since both bars launch actions/shortcuts rather than staying on a permanently selected tab, how should the liquid-glass lens behave?
**A:** Appears on touch and glides smoothly as you drag across items, activating the item under your finger on release (horizontal scroll still works when the dock overflows).

**Q2.** When Bar Effects & Animations is ON and only a few tiles are docked on the main menu, how wide should the Bottom Floating Bar be?
**A:** Wrap content and center horizontally like a sleek floating pill (expanding up to screen width minus side margins, and scrolling horizontally when many tiles are docked).

### Business Logic and Edge Cases
**Q3.** When Auto-hide on Scroll hides the Edit Mode Action Bar in file browsers, what should happen to the Tools FAB?
**A:** Keep the Tools FAB and other FABs in place and only slide the Edit Mode Action Bar down/up so FABs never jump mid-scroll.

### Anything Else
**Q4.** Should we cleanly revert the previous broken code edits (the 9 modified feature files) before starting implementation?
**A:** Yes — cleanly revert the previous attempt's broken edits before implementing the new plan.

## Spec / Plan Impact
- No contradictions with `.plans/spec.md`. All four answers refine concrete interaction and layout behavior:
  - Liquid-glass lens is touch-driven (appears on press, glides smoothly across visible items during drag, activates the hovered item on release or cancels if dragged off; yields to horizontal scrolling when the dock overflows).
  - Main menu Bottom Floating Bar wraps content and centers horizontally when Bar Effects & Animations is ON (capped at available width with horizontal scrolling for overflow).
  - Edit Mode Auto-hide on Scroll only translates `FloatingQuickActionBar` without moving or jumping `fabTools` / `fabPaste`.
  - Cleanly revert the previous broken edits in the 9 feature files before executing the new implementation.

## Confirmed — Ready for /plan
All clarifying questions are answered and recorded. No open ambiguities remain. Proceed to `/plan` (then `/tasks`).
