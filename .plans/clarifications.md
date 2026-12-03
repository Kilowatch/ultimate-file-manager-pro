# Clarifications: Android TV Focus Highlight & Unfocused Button Readability Standard

## Status
Answers received — ready for `/plan` (and `/tasks` once plan is approved)

## Questions and Answers

### UI and Layout

**Q1.** How should Primary TV buttons look when UNFOCUSED compared to the standard Cancel button?
**A:** Unify both Primary and Cancel buttons on the same standard: frosted glass background + strong visible border + crisp white text when unfocused, transitioning to bright yellow fill + amber glow + dark text when focused (Primary buttons distinguished by bold text).

**Q2.** How should specialized TV buttons (Danger/Delete red buttons and legacy Blue buttons) be handled?
**A:** Keep Danger/Delete buttons focusing Red (with crisp white text in both unfocused and focused states), and convert legacy Blue buttons to the standard Yellow focus (white text unfocused -> yellow fill with dark text focused).

### TV-Specific

**Q3.** How should non-button TV cards (such as storage tiles, file/media cards, and blue-glass option cards) behave when focused?
**A:** Use solid yellow fill for all TV Settings rows, list rows, option cards, and buttons; keep glowing outline borders on media/storage tiles where thumbnails or custom card colors are shown so underlying artwork and tile colors remain visible.

**Q4.** How should the pinned Search Bar in TV Settings highlight when focused via D-pad?
**A:** Highlight the search bar container with a bright yellow border/glow while keeping the input interior dark with white text so typing, cursor, and hint remain readable.

## Spec / Plan Impact
- **spec.md:** No contradictions; all four answers concretely resolve visual details left open in `spec.md` (unifying Primary & Cancel unfocused styling, keeping Danger buttons red while converting Blue buttons to yellow, preserving outline focus on media/storage tiles with thumbnails/colors, and using a yellow border/glow on the TV Settings search bar). No rewrite of `spec.md` is required.
- **plan.md:** Not yet generated for this specification; these confirmed answers will directly guide `/plan`.

## Confirmed — Ready for Next Phase
All clarification questions have been answered and recorded. No ambiguities remain; proceed to `/plan` to design the implementation (and then `/tasks` once the plan is approved).
