# Clarifications: Hide Storage Location Dropdown When Only One Location Exists

## Status
Answers received — ready for /tasks

## Questions and Answers

### Error Handling and Loading States
**Q1.** When the currently active external storage is unmounted while one of the three screens is open, how should the fallback to the remaining storage be communicated?
**A:** Silent fallback — seamlessly switch to the remaining storage location and refresh content without a toast (no new strings needed).

## Spec / Plan Impact
No changes to `.plans/spec.md` or `.plans/plan.md` are required. The silent fallback aligns with the existing plan (no new string resources, no Toast, and no translation sync step needed).

## Confirmed — Ready for /tasks
All questions have been answered and no spec or plan changes are outstanding. Ready to proceed to `/tasks`.
