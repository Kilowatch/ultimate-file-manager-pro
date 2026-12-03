# Clarifications: Android TV Elevated Access Redesign & Network Browser Crash Fix

## Status
Answers received — ready for `/plan` (and `/tasks`)

## Questions and Answers

### UI and Layout
**Q1.** What horizontal split proportion do you prefer for the two-column Elevated Access TV dashboard?
**A:** ~40% Left (Status, Active Service Info & Setup Guide) / ~60% Right (Manager cards). This gives the manager cards generous horizontal room so icons, titles, badges, status lines, Allow App Access toggles, and action buttons stay crisp and never wrap awkwardly.

**Q3.** When content overflows on smaller displays (720p) or with long translations, how should the two columns scroll?
**A:** Independent vertical scrolling per column (with fading vertical scrollbars), so the Hero Status remains visible in the left column even if the right column scrolls on smaller viewports or when all conditional elements are expanded.

### TV-Specific Navigation & Focus
**Q2.** Where should initial D-pad focus land when opening the Elevated Access screen on TV?
**A:** First interactive control in the Managers column (Porter's primary action/download/toggle), falling back to Recheck Status / Back if no manager control is focusable yet.

## Spec / Plan Impact
- **No changes required to `spec.md`:** All three answers refine concrete layout and focus details within the existing requirements (`FR-01`, `FR-07`, `FR-08`).
- **`plan.md`:** Not yet created; these confirmed decisions will be incorporated directly into `/plan`.

## Confirmed — Ready for /plan
All ambiguities are resolved and no spec changes are outstanding. Proceed with `/plan` (then `/tasks`).
