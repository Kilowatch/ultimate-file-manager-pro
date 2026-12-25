# Clarifications: Storage Analyzer Contrast Corrections & `.nomedia` Duplicate Exclusion (Issue #106)

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** For selected Detection/Min Size chips and primary filled buttons in Dark/AMOLED/Curated Dark themes (where `colorPrimary` is a light pastel like `#80D0F5` or `#E8C98A`), which text color should be used?
**A:** Use `?attr/colorOnPrimary` (white in Light theme; dark ink on light-pastel Dark/AMOLED/Curated Dark primaries for WCAG AA contrast).

**Q2.** The root cause of Issue #106's black text on Custom Canvas light wallpapers is `ThemeHelper.applyAdaptiveActivityInk()` overwriting `MaterialButton`/FAB text colors. Should we fix this globally in `ThemeHelper.kt`?
**A:** Fix globally in `ThemeHelper.applyAdaptiveActivityInk()` by skipping `MaterialButton`/`Chip`/non-`CompoundButton` `Button` subclasses across all Activities.

### Business Logic and Edge Cases
**Q3.** Should we also apply `.nomedia` exclusion to Search's "Find Duplicates" (`FileIndexDao.getDuplicates`) and fix `FolderDuplicateFinderActivity`'s scope toggle buttons in this pass?
**A:** Yes — also exclude `.nomedia` in `FileIndexDao.getDuplicates` (Search Find Duplicates) and fix `FolderDuplicateFinderActivity`'s scope toggle contrast.

## Spec / Plan Impact
- **Q1 & Q2:** Already aligned with [plan.md](file:///F:/Share/UFM/.plans/plan.md).
- **Q3:** Minor additive update applied to [plan.md](file:///F:/Share/UFM/.plans/plan.md) to include:
  - `FileIndexDao.getDuplicates` (`L189-194`) in the SQL `.nomedia` exclusion list.
  - `FolderDuplicateFinderActivity.kt` (`L319, L327`) and `activity_folder_duplicate_finder.xml` (`L95-118`, `L451-467`, `L583-604`) for `?attr/colorOnPrimary` contrast compliance.

## Confirmed — Ready for /tasks
All clarification questions have been answered and [plan.md](file:///F:/Share/UFM/.plans/plan.md) is updated and aligned. Ready to proceed with `/tasks`.
