# Clarifications: Customize Player Controls — Drag Reorder & Live Layout Preview

## Status
Answers received — ready for `/tasks` (and `/plan` if not yet run)

## Questions and Answers

### UI and Layout
**Q1.** In the top Live Layout Preview bar inside Customize Player Controls, how should each enabled control be displayed?
**A:** Compact icon-only buttons matching the actual player overlay icons (with tooltip/contentDescription).

**Q2.** In the live media player UI, how should the configured order and visibility of all 18-20 controls be applied?
**A:** A single customizable control bar/strip in the player overlay (e.g., top/quick-action bar) that renders all enabled controls in exact configured order, plus hiding/showing existing fixed buttons like Repeat/Shuffle/Subtitles/Audio/Speed when toggled.

**Q3.** If the user enables many controls in the live player, how should the player overlay handle overflow?
**A:** Horizontal scrollable icon bar in the player overlay so any number of enabled controls remain accessible without crowding.

### Navigation and Entry Points (Android TV)
**Q4.** On Android TV, how should the user enter D-pad reorder mode for a control row?
**A:** Focusable Reorder icon button on the right of each TV row (click to enter D-pad Up/Down move mode, click/Back to drop); clicking the main row toggles Enabled/Disabled.

## Spec / Plan Impact
- **spec.md:** No contradictions or invalidations. The answers provide concrete UI behavior for FR-02 (icon-only live preview bar), FR-04 (focusable Reorder icon button on TV rows), and FR-06 (horizontal scrollable customizable control bar + visibility synchronization of fixed buttons such as Repeat/Shuffle/Subtitles/Audio/Speed).
- **plan.md:** Not yet generated; these clarifications will directly inform `/plan` and `/tasks`.

## Confirmed — Ready for /tasks
All ambiguities are resolved and no spec changes are outstanding. Proceed with `/tasks` (or `/plan` first if architectural planning is desired).
