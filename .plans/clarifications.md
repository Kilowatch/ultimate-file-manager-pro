# Clarifications: Eliminate Rectangular Corner Shadow Artifacts on Floating Pill Bars

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** How should shadow elevation behave between flat mode (effects off) and glass mode (effects on)?
**A:** Keep Main Menu floating bar (`cardFloatingBar`) flat (`0dp`) when effects are off, and match Floating Quick Action Bar flat mode to glass mode (`8dp`).

**Q2.** How strong should the soft pill shadow be in Light theme?
**A:** Reuse the existing glass-mode Light theme shadow colors (`0x33000000` / 20% spot, `0x1A000000` / 10% ambient) in flat mode too.

### Testing and Acceptance
**Q3.** Which Android version should be treated as the primary reproduction target for the screenshot?
**A:** Standard Android 9+ (API 28+) device; ensure API 26–27 gracefully falls back with an unclipped rounded shadow via `clipChildren = false` / `clipToPadding = false` and `outline.setRoundRect(...)`.

## Spec / Plan Impact
None — all three answers align with [spec.md](spec.md) and [plan.md](plan.md) as written.

## Confirmed — Ready for /tasks
All questions are answered and no spec or plan changes are outstanding. Proceed with `/tasks`.
