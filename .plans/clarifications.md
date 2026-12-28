# Clarifications: First-Page Document & Openable File Thumbnails

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** Should document thumbnails display a small corner format badge (like PDF / DOCX / XLSX) over the preview?
**A:** No corner badge overlay — thumbnails should look clean like a regular PNG image thumbnail (clean full-bleed first-page or cover preview with only a subtle 1px edge border on light pages so white pages remain crisp on Light Mode backgrounds).

**Q2.** What visual style should source code and config file thumbnails (`.kt`, `.py`, `.json`, `.xml`, `.yaml`, `.sh`, etc.) use?
**A:** Dark IDE-style code card (subtle slate background, light monospace text, line-number gutter) to visually distinguish code/JSON/XML/config files from white prose documents.

### Business Logic, Privacy & State
**Q3.** How should thumbnails behave when browsing decrypted files inside a Vault (`vault_mirror/`)?
**A:** Skip thumbnails inside Vault completely — show generic file icons only, with zero memory or disk preview of decrypted Vault files (both `LocalThumbnailCacheManager` and `FileAdapter` bypass thumbnail loading/caching for `PlaybackResumePolicy.isPrivateOrVaultPath(...)`).

**Q4.** When the user toggles Document Thumbnails OFF in Settings, what should happen to already-cached document thumbnails?
**A:** Keep cached WebP files on disk and simply hide/skip them while OFF so re-enabling is instant; the existing **Clear Cache** button continues to wipe all cached thumbnails.

## Spec / Plan Impact
- **No architectural changes required to `spec.md` or `plan.md`.** All four answers lock in concrete visual and behavioral details directly within the existing design:
  - `DocumentThumbnailRenderer` will NOT draw a corner text badge (`PDF`/`DOCX`/etc.) on top of rendered thumbnails; previews render cleanly like PNG images with a subtle 1px edge border on light pages.
  - Code/config files (`TEXT_CODE`) render as dark IDE-style cards with a line-number gutter and light monospace text.
  - Both `LocalThumbnailCacheManager` and `FileAdapter` will skip thumbnail loading and caching completely for `PlaybackResumePolicy.isPrivateOrVaultPath(...)` paths.
  - Toggling Document Thumbnails OFF does not purge existing cached `.webp` files on disk.

## Confirmed — Ready for /tasks
All ambiguities have been resolved and confirmed. Proceed to `/tasks` to generate the ordered implementation task list.
