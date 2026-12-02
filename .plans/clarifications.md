# Clarifications: Show / Hide File Extensions

## Status
Answers received — ready for `/plan` (and `/tasks` once planned).

## Questions and Answers

### Navigation and Entry Points
**Q1.** Where in the file browser should the Show / Hide File Extensions quick toggle live?
**A:** Sort & Filter sheet (next to Show Hidden Files & Group by Date), supporting both **Global** and **Per-Folder** scope (just like Show Hidden Files) so extensions can be hidden or shown for just a selected folder.

**Q2.** How should Settings expose Show / Hide File Extensions?
**A:** Inside the existing File Name Display dialog (matching Onboarding's two sections: File Extensions on top + File Name Length below, reflected in the Settings card subtitle).

### Business Logic and Edge Cases
**Q3.** When extensions are hidden, how should compound extensions like `.tar.gz` or `.tar.xz` be handled?
**A:** Hide known compound extensions completely (e.g., `archive.tar.gz` → `archive`, matching existing middle-truncation logic).

**Q4.** Which secondary file-listing views should respect the Hide File Extensions setting?
**A:** Main file browsers (Local/SAF, Network/Cloud, Search, Category, Flat View) plus Recycle Bin & Favorites. (Vault, Archive Viewer, Duplicate Finder, and Large Files Finder remain unchanged and continue showing full filenames.)

### UI and Layout
**Q5.** What UI control style should the File Extensions section at the top of Onboarding (and the Settings dialog) use?
**A:** Two glass option cards ("Show Extensions" / "Hide Extensions", matching the Show Hidden Files onboarding style).

## Spec / Plan Impact
The following answers refine `.plans/spec.md` and should be reflected in `spec.md` (and carried into `/plan`):
1. **Compound Extensions (Q3):** `spec.md` currently states that `archive.tar.gz` strips only `.gz` leaving `archive.tar`. Updated behavior: known compound extensions (`.tar.gz`, `.tar.bz2`, `.tar.xz`, `.tar.zst`, `.tar.br`, `.tar.lz4`, `.user.js`) are stripped completely (`archive.tar.gz` → `archive`), while non-compound multi-dot filenames (e.g., `ProjectReport.v2.Final.docx`) still strip only the final extension (`.docx`).
2. **Browser Quick Toggle & Toolbar Customization (Q1):** FR-07 is placed in the **Sort & Filter sheet** (next to Show Hidden Files & Group by Date) and supports both **Global** and **Per-Folder** scope (matching `showHidden`). FR-10 (Toolbar Icons customization) is not needed since no standalone toolbar icon is added.
3. **Secondary View Scope (Q4):** FR-02 specifically covers Main file browsers (Local/SAF, Network/Cloud, Search, Category, Flat View), Recycle Bin, and Favorites. Vault, Archive Viewer, Duplicate Finder, and Large Files Finder are explicitly out of scope.
4. **Settings & Onboarding UI (Q2, Q5):** Settings exposes the option inside the existing **File Name Display** dialog (and reflects the state in the Settings card subtitle), using two glass option cards ("Show Extensions" / "Hide Extensions") in a dedicated top section matching Onboarding.

*(Note: `.plans/plan.md` has not yet been written for this feature — the existing `plan.md` in `.plans/` is from an earlier feature and will be replaced during `/plan`.)*

## Confirmed — Ready for Next Phase
All ambiguities are resolved. Once you confirm whether you'd like `.plans/spec.md` updated with the four refinements above, proceed to `/plan` (then `/tasks`).
