# Clarifications: Separate Favorite Folder Navigation from Last Opened Location

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Error Handling and Loading States
**Q1.** When an external Favorite shortcut targets a deleted or unavailable network share and redirects to the main storage screen (`StorageBrowserActivity`), should that redirect leave **Last Opened Location** unchanged?
**A:** (Recommended) Keep **Last Opened Location** intact — pass the isolation flag on the redirect so the home screen displays the error without overwriting the saved location.

### Documentation & Repository Policy
**Q2.** Should we also update `CHANGELOG.md` during `/implement` with no version bump?
**A:** (Recommended) Yes — include a `CHANGELOG.md` entry under the current version header with no version bump (per repo policy).

## Spec / Plan Impact
- **`spec.md`:** No changes needed — Q1 directly confirms the existing Edge Cases & Error States requirement (*"Opening the broken Favorite shortcut shows the existing shortcut error/fallback flow and must not overwrite the user's saved Last Opened Location with an error screen or fallback location"*).
- **`plan.md`:** Updated to propagate `LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT = true` on `NetworkBrowserActivity`'s missing-share redirects (lines 702–705, 721–724, 739–742) and to skip `recordStorageBrowser()` in both `LastLocationManager.onActivityResumed()` (lines 195–201) and `StorageBrowserActivity.onResume()` (lines 1497–1499) when `LastLocationManager.isFromFavoriteShortcut(intent)` is `true`.

## Confirmed — Ready for `/tasks`
All questions are answered and `plan.md` has been updated to match. No outstanding decisions remain.
