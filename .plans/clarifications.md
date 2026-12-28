# Clarifications: Reliable Recent Files Refresh Fix & Custom Canvas Mode Support (Mobile)

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Custom Canvas — Edit Mode Removal
**Q1.** If the user deletes the Recent Files card inside Custom Canvas Edit Mode, what should happen to the Settings toggle?
**A:** Remove from Custom Canvas only (`recents_canvas_card_removed = true`, keeping the Settings toggle ON for Modern Categorized; the user can re-add it via Custom Canvas **Add Card** or re-toggle the setting ON in Settings).

### Custom Canvas — Allowed Card Sizes
**Q2.** Which card sizes should be allowed when resizing the Recent Files card in Custom Canvas?
**A:** `4×2` (default) and `2×2` only (2-row minimum height so the header and scrollable file list always have comfortable space).

*(All prior clarifications from the initial Issue #100 pass — vertical compact rows, `1–200` custom count with default `5`, compact "View all" action, independent toggle with helper note when Track Recent Files is OFF, and respecting global Show Thumbnails — remain in effect.)*

## Spec / Plan Impact
- **Q1:** Matches `plan.md` (`recents_canvas_card_removed` in `RecentsSettingsManager`). No architectural change required.
- **Q2:** Updated [spec.md](file:///F:/Share/UFM/.plans/spec.md) (`FR-10a`) and [plan.md](file:///F:/Share/UFM/.plans/plan.md) (`CanvasCardType.RECENT_FILES.allowedSizes() = listOf(S2x2, S4x2)`).

## Confirmed — Ready for `/tasks`
All clarification questions are answered and both `spec.md` and `plan.md` are fully aligned. No open ambiguities remain; ready to proceed to `/tasks`.
