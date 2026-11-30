# Clarifications: Interactive Mobile Tab Gestures Guide & Horizontal Tab Swiping

## Status
Answers received — ready for `/plan` (and `/tasks` once `/plan` is approved).

## Questions and Answers

### UI and Layout / Gesture Scope
**Q1.** Where should swiping left/right switch between open tabs?
**A:** Swipe on the browser content area (file list/grid) only; tab strip horizontal drag stays reserved for scrolling tabs.

### Business Logic and Edge Cases
**Q2.** How should horizontal tab swiping behave when files are selected (multi-select mode)?
**A:** Disable horizontal tab swiping while in multi-select mode so selecting files never accidentally switches tabs. Re-enable swiping once selection mode is exited.

**Q5.** If a user taps Next on Steps 1–2 (so only 1 tab is open when reaching Switch, Reorder, and Close), how should the guide handle those steps?
**A:** Keep their single tab untouched — still show the animated gesture cue and explanation, and let them tap Next/Done to continue (and on Step 6, if they swipe up on their sole tab, acknowledge completion without closing it).

### Navigation and Entry Points
**Q3.** Where should users be able to replay the interactive guide on demand?
**A:** Tabbed Browser options menu only ("Tab Gestures Guide"). No separate Settings card/row is needed.

**Q4.** When the interactive guide is open, what should pressing the system Back button / gesture do?
**A:** Go back to the previous step, and dismiss the guide if on Step 1 (never exiting Tabbed Mode directly while the guide is open).

## Spec / Plan Impact
- **spec.md:** All five answers align cleanly with `.plans/spec.md` and resolve the minor ambiguities in `FR-05` (menu-only replay), `FR-06`/`FR-09` (browser content area only, disabled during multi-select mode), and Back-button / single-tab edge cases. No breaking changes to `spec.md` are required.
- **plan.md:** Not yet generated for this feature. All confirmed decisions above will be incorporated directly into `/plan`.

## Confirmed — Ready for Next Phase
All clarification questions have been answered and recorded. Since `/plan` has not been run yet for this feature, run `/plan` next to design the architecture (including researching the latest Android spotlight/guide dependency and auditing R8 rules), and then `/tasks`.
