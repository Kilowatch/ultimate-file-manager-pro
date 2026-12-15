# Clarifications: Dynamic Twin Window Resizing (Mobile & Tablets)

## Status
Answers received — ready for /tasks

## Questions and Answers

### UI and Layout
**Q1.** How should the resize divider handle look and respond to touch?
**A:** Centered glass pill handle (40dp×4dp / 4dp×40dp inside a 96dp×32dp touch target) so pane toolbar buttons remain unblocked.

### Business Logic and Edge Cases
**Q2.** When closing or exiting fullscreen on Pane 1's embedded media player, what split ratio should Twin Window restore?
**A:** Restore the user's saved split ratio when exiting fullscreen or closing the media player.

## Spec / Plan Impact
None — both confirmed answers align with [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [plan.md](file:///F:/Share/UFM/.plans/plan.md). No updates to `spec.md` or `plan.md` are required.

## Confirmed — Ready for /tasks
All ambiguities are resolved and no plan changes are outstanding. Ready to proceed to `/tasks`.
