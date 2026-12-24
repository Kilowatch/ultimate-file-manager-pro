# Clarifications: Fix Media Player Crash from Integer/Float Preference Type Mismatch

## Status
Answers received — ready for /tasks

## Questions and Answers

### Data and State
**Q1.** Which floating-point preference keys should receive safe read/repair and type-safe backup restore?
**A:** (Recommended) All 4 known float keys (`subtitle_custom_text_size`, `hold_speed_multiplier`, `horizontal_split_ratio`, `vertical_split_ratio`).

### Error Handling and Loading States
**Q2.** When restoring a backup that contains a non-numeric value (e.g. string or boolean) for a known float key, what should happen?
**A:** (Recommended) Skip the malformed entry during restore (leaves existing value or default untouched).

### Business Logic and Edge Cases
**Q3.** When an out-of-range integer is converted to a float during in-place repair (e.g. `5` for subtitle text size), should it be clamped before saving back?
**A:** (Recommended) Clamp to valid bounds before repairing the stored value in place.

### Data and State (Backup Format)
**Q4.** How should floating-point values be represented in exported settings backups?
**A:** (Recommended) Keep current JSON format (export as `Double`; enforce `Float` type on restore via `FLOAT_PREF_KEYS`).

## Spec / Plan Impact
No changes to `.plans/spec.md` or `.plans/plan.md` are required — all four confirmed decisions align directly with the existing specification and implementation plan.

## Confirmed — Ready for /tasks
All questions are answered and no plan changes are outstanding. Proceed by running `/tasks`.
