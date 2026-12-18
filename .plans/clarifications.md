# Clarifications: Download Manager & P2P Notice Dialog Scrollability and Action Accessibility

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** Where should the "I understand" checkbox row (`cardLegalAgree`) sit in the mobile P2P notice dialog?
**A:** Inside the scrollable area with the header and disclosure card (maximizes scrollable space so the pinned action buttons never clip in landscape or at huge font scales).

**Q2.** How should overflow/scrollability be indicated when the disclosure text exceeds the available height?
**A:** Always visible when content overflows (`android:fadeScrollbars="false"`) with a `1dp` divider (`@color/mobile_file_divider`) above the pinned action buttons.

## Spec / Plan Impact
- **spec.md:** No changes required. Confirmed FR-04 ("I understand" checkbox inside the scrollable area) and NFR-02 (always-visible scrollbar when overflowing + divider).
- **plan.md:** No changes required. Both answers match the design already documented in `.plans/plan.md`.

## Confirmed — Ready for /tasks
All ambiguities are resolved and no spec or plan changes are outstanding.
