# Clarifications: Fix Smart Bookmarks Saving Browser Preview/Favicon Instead of Web URL (Issue #102)

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Business Logic and Edge Cases
**Q1.** If an unlisted third-party browser (or an Android ROM that omits `callingPackage`/`referrer`) shares a web URL with MIME type `*/*` and a single attached preview URI, how should it be classified?
**A:** Treat `*/*` + valid web URL + single URI as `WEB_LINK` regardless of source package (explicit `image/*`, `video/*`, `audio/*`, `application/*`, and multi-URI shares still stay `MEDIA_FILES`).

### Error Handling and Loading States
**Q2.** When guarding browser launches so only `http://` and `https://` URLs are opened, what should happen if a bookmark somehow contains a non-http(s) URL?
**A:** Silently ignore (no-op) so no new string resources are needed, matching existing `runCatching` behavior.

## Spec / Plan Impact
- **spec.md:** Fully consistent with FR-01 and NFR-04; no changes required.
- **plan.md:** Updated `BookmarkShareClassifier.classify()` rule so `*/*` + valid web URL + `uriCount == 1` classifies as `WEB_LINK` (`hasFallbackPreviewUri = true`) without requiring `sourcePackage` to match a known browser list, and updated the unit test list accordingly.

## Confirmed — Ready for /tasks
All questions are answered and `.plans/plan.md` has been aligned. Ready to proceed to `/tasks`.
