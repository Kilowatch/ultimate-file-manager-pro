# Clarifications: SMB Sort & Filter Enforcement and Advanced Sync New-File Triggering

## Status
Answers received — ready for `/plan` (and `/tasks` once `/plan` is approved)

## Questions and Answers

### Data and State
**Q1.** Per-folder sort settings in UFM currently store sort mode, sort order, file-type filter, date filter, size filter, tags, show-hidden, group-by-date, view mode, show-extensions, and an "Apply to subfolders" (recursive) flag. Should SMB Server mode and Share mode honor all of these per-folder properties (including recursive inheritance from parent SMB folders/shares), or only sort mode/order and file-type/hidden filters?
**A:** Honor ALL per-folder properties (sort mode, sort order, file-type filter, date filter, size filter, tags, show-hidden, group-by-date, view mode, show-extensions, and Apply to Subfolders recursive inheritance).

### Business Logic and Edge Cases
**Q2.** Currently, `upload` and `twoway` Advanced Sync skip subdirectories completely, while only `download` has a `downloadSubfolders` toggle. How should recursive subfolder syncing be controlled across sync directions?
**A:** Generalize the existing toggle to **"Include subfolders"** across all directions (`upload`, `download`, `twoway`, and local-to-local), preserving directory structure on the destination, and defaulting to **ON** for new profiles (existing profiles retain their persisted boolean value for backward compatibility, or honor the field across all directions).

**Q3.** On Android, keeping real-time folder monitoring alive when UFM is closed/swiped away has a platform trade-off. Which behavior do you want when at least one Instant Sync profile is enabled?
**A:** **Both** — Run a lightweight Foreground Service (with a low-priority, silent persistent notification while at least one Instant Sync profile is enabled, and automatic restart on `BOOT_COMPLETED`) for true instant detection, **plus** a WorkManager fallback (`ContentUriTrigger` / periodic catch-up) if the service is ever stopped by OEM battery killers.

**Q4.** Instant Sync watches the local folder (`localUri`). Confirm which sync directions use instant local folder watching?
**A:** Instant local folder watching triggers `upload`, `twoway`, and local-to-local profiles when new/modified files appear locally; `download`-only profiles (remote → local) rely on scheduled/interval sync runs.

**Q5.** When a file is added or updated in the watched folder, should Advanced Sync also re-sync if a file with the same name is overwritten/modified (different size or newer modification time), or only when the file does not yet exist on the destination?
**A:** Sync **both** brand-new files AND modified/overwritten files (different size or newer modification time), while still honoring the profile's conflict strategy for `twoway` sync.

### Strings and Android TV
**Q6.** If generalizing the subfolders toggle (Q2), confirm updating the Mobile + TV label string and running translation sync?
**A:** Yes — update the English string resource for the generalized "Include subfolders" toggle on both Mobile and TV Advanced Sync Edit screens, delete the stale key from all non-English `values-*/strings.xml` files per the String Updates & Translation Cleanup rule, run `python -u translate_strings.py verify`, and preserve full Android TV D-pad focus/readability compliance.

## Spec / Plan Impact
- **Minor refinements to `.plans/spec.md` (worth noting before `/plan`):**
  1. **Q1:** Clarifies that SMB per-folder overrides cover all `SortFilterState` properties (including `dateFilter`, `sizeFilter`, `activeTags`, `groupByDate`, `viewMode`, `showExtensions`, and `isRecursive` subfolder inheritance).
  2. **Q2 & Q6:** Generalizes the existing `downloadSubfolders` switch in Advanced Sync Edit (Mobile & TV) to **"Include subfolders"** for all sync directions (defaulting to ON for new profiles), which updates one existing UI toggle/string rather than keeping the UI untouched.
  3. **Q3:** Explicitly approves a lightweight silent Foreground Service + WorkManager fallback for background/app-closed Instant Sync monitoring.
  4. **Q5:** Expands file-change detection in Advanced Sync to cover modified/overwritten files (size or newer mtime) in addition to brand-new files.
- **`.plans/plan.md`:** Does not exist yet for this feature; these answers will feed directly into `/plan`.

## Confirmed — Ready for Next Phase
All 6 clarification questions have been answered and recorded. Let me know if you want `.plans/spec.md` updated with the minor refinements above, or run `/plan` to proceed to architectural design (followed by `/tasks`).
