# Clarifications: Variable Hold-to-Speed Scrubbing in UFM Media Player

## Status
Answers received — ready for /tasks

## Questions and Answers

### Data and State
**Q1.** Player Settings already has a Hold Speed Multiplier setting (default `2.0x`). Which starting speed should long-press use?
**A:** Start at the user's configured Hold Speed setting (defaults to `2.0x`) and scrub up to `4.0x` in `0.25x` steps.

### Navigation and Entry Points
**Q2.** Currently in Twin Window, long-pressing opens the Playback Speed bottom sheet. How should Twin Window behave?
**A:** Replace long-press in Twin Window with variable hold-to-speed (the speed button in controls still opens the speed sheet).

### UI and Layout / Gesture Ergonomics
**Q3.** How should horizontal drag distance map to each `0.25x` speed step?
**A:** Fixed compact step distance (~28–32dp per `0.25x` step, ~240dp total to reach `4.0x`), and if started near the right edge, allow reaching `4.0x` within the remaining space.

### Business Logic and Edge Cases
**Q4.** When should the long-press variable speed gesture be active?
**A:** Only when video is playing and gestures are enabled & unzoomed (matches current hold-to-speed gate; paused video ignores it).

## Spec / Plan Impact
- **Minor Spec Refinement (FR-01, FR-03, FR-06):** `spec.md` currently states a fixed `2.0x` starting speed. Based on **Q1**, the starting speed is the user's configured Hold Speed Multiplier setting (default `2.0x`, clamped/stepped up to `4.0x` in `0.25x` increments). If the user has set a custom base hold speed (e.g., `1.5x` or `2.5x`), scrubbing starts from that base speed and steps in `0.25x` increments up to `4.0x` (clamped to `[baseHoldSpeed, 4.0x]`).
- **Paused Video Edge Case:** Based on **Q4**, long-press hold-speed is explicitly ignored when video playback is paused.
- **No `plan.md` exists yet:** `/plan` has not been run yet, so these clarifications will directly inform `/plan` and `/tasks`.

## Confirmed — Ready for /tasks
All 4 clarifying questions have been answered and recorded. No blocking ambiguities remain. (Note: `/plan` has not been run yet; you may run `/plan` or `/tasks` next — per the SDD pipeline, `/plan` designs the architecture before `/tasks`.)
