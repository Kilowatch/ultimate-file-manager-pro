# Clarifications: One-Time Permanent Delete Toggle in Recycle Bin Confirmation Dialog

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Business Logic and Edge Cases
**Q1.** When a multi-selection has mixed per-folder rules (some Move to Bin, some Permanent Delete), how should the toggle behave?
**A:** Hide the toggle for mixed-rule selections (show only when all items are in Move to Bin mode).

**Q2.** Since Network Browser (standalone & tabbed) also uses the shared Recycle Bin dialog for supported shares, should the toggle appear there too?
**A:** Yes — show the toggle for network/cloud shares that use the Recycle Bin too. (Only remote/cloud deletions that do *not* use Recycle Bin remain excluded.)

### Strings and Localisation
**Q3.** What label should the primary confirm button show when "Delete permanently" is toggled ON?
**A:** Reuse the existing `R.string.delete_confirm` (`"Delete Forever"`) string so it matches the current permanent delete confirmation dialog.

### TV-Specific
**Q4.** On Android TV, where should D-pad focus sit right after the user toggles "Delete permanently" ON?
**A:** Keep focus where it is on the toggle row — do not jump focus away from the toggle when toggled.

## Spec / Plan Impact
- **No architectural changes needed to [plan.md](file:///F:/Share/UFM/.plans/plan.md).** All four answers align with the existing plan (toggle shown only when `classification.isAllRecycleBin` / `recycleEnabled == true`, reuses `R.string.delete_confirm`, includes `NetworkBrowserActivity` and `NetworkBrowserFragment`, and keeps TV focus on `rowDeletePermanent` when toggled).
- Note on [spec.md](file:///F:/Share/UFM/.plans/spec.md): Q2 confirms that network/cloud shares using the shared Recycle Bin flow are in scope; only deletions that do not use Recycle Bin remain out of scope. No rewrite is required unless you prefer to update the wording in `spec.md`.

## Confirmed — Ready for `/tasks`
All questions are answered and no plan changes are outstanding. Proceed by running `/tasks`.
