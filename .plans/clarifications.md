# Clarifications: Resilient Missing-File Handling Across Background Local-File Read Workflows

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** For Standalone local paste (`FileBrowserActivity`) when one or more source files vanish mid-batch, how should the summary be presented?
**A:** Upgrade `FileBrowserActivity` paste to use `TransferResultDialogHelper` (glass dialog listing skipped/missing items, matching Tabbed, Twin Window & Network browsers).

### Business Logic and Edge Cases
**Q2.** During archive creation (ZIP/TAR/7z) or Vault folder encryption, if EVERY selected file vanishes before being read (0 files succeeded), what should happen?
**A:** Delete any empty/partial archive (or empty vault entry) and show a clear "selected file(s) no longer exist" message.

### Error Handling and Loading States
**Q3.** When a background `SyncWorker` or `AdvancedSyncWorker` run skips vanished local files (`ENOENT`), how should it be surfaced to the user?
**A:** Update sync status / existing sync notification text with the skipped count, without posting an extra separate error notification.

### Strings and Localisation
**Q4.** How should the 4 net-new localized summary string keys be handled?
**A:** Add the 4 net-new keys to English `values/strings.xml` only (no existing keys modified, so existing translations stay intact).

## Spec / Plan Impact
- **`.plans/spec.md`:** No changes required — all 4 answers align directly with FR-02, FR-03, FR-07, FR-08, NFR-04, and the "All Items Missing in a Batch" edge case.
- **`.plans/plan.md`:** No architectural changes required — Q1 confirms wiring `TransferResultDialogHelper` in `FileBrowserActivity.performPaste`, Q2 confirms deleting empty archives/vault entries when 0 files succeed, Q3 confirms updating existing sync status/notification text only, and Q4 confirms English-only net-new keys in `app/src/main/res/values/strings.xml`.

## Confirmed — Ready for /tasks
All clarification questions have been answered and no spec or plan changes are outstanding. Proceed by running `/tasks`.
