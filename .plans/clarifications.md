# Clarifications: Multi-Selection File Info Location & Recent Files Details

## Status
Answers received — ready for /tasks

## Questions and Answers

### UI and Layout
**Q1.** Should the scrollable per-file details list appear only in Recent Files mode, or on all multi-location screens?
**A:** Only in Recent Files mode (`All`, `Documents`, `Images`, `Videos`, `Audio` tabs); other screens show `"Multiple Locations"` in the summary `Location` row without the per-file breakdown.

**Q2.** Which details should each file row show in the scrollable per-file breakdown?
**A:** File icon + filename, parent folder path, and size + modified date/time.

**Q3.** In Recent Files mode, how should the summary `Location` row behave when the per-file breakdown is shown?
**A:** Show `"Multiple Locations"` in the summary `Location` row above the per-file breakdown (when parent directories differ; show the shared folder path when all selected items share the same parent directory).

### Business Logic and Edge Cases
**Q4.** How should the per-file breakdown handle very large multi-selections (e.g., Select All with hundreds of files)?
**A:** Cap the per-file breakdown at 100 items with a `"+ N more items"` note (while the summary header and totals still count all selected items).

### TV-Specific
**Q5.** Should the per-file breakdown also be shown on Android TV?
**A:** Both Mobile and Android TV get the per-file breakdown and `"Multiple Locations"` fix, with D-pad scroll/focus support and standard TV focus/unfocused contrast.

## Spec / Plan Impact
- All answers align with `.plans/spec.md` (`FR-01` through `FR-05` and Edge Cases).
- No changes to `.plans/spec.md` are required before proceeding; the 100-item cap with `"+ N more items"` note concretizes the "Large Number of Selected Files" edge case for implementation.
- `.plans/plan.md` has not been created for this feature yet.

## Confirmed — Ready for /tasks
All questions are answered and confirmed. Ready to proceed to `/tasks` (or `/plan` if architectural planning is desired first).
