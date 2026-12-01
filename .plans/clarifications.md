# Clarifications: Empty Folder Cleaner (Issue #69)

## Status
Answers received — ready for `/plan` (and `/tasks` once `/plan` is approved)

## Questions and Answers

### Navigation and Entry Points
**Q1.** How should Empty Folder Cleaner be accessed inside Storage Analyzer?
**A:** Use a dedicated action card/button inside Storage Analyzer (works on both indexed and non-indexed drives without adding a 7th tab) that launches a **new dedicated Activity**. The Activity must:
- Allow selecting/switching the target storage volume (storage picker) when scanning at the drive level.
- Display each matched folder's location/path clearly.
- Provide **Select All / Deselect All** as well as manual per-folder selection.

**Q2.** When should Empty Folder Cleaner appear in the File Browser?
**A:** Only when **1 folder is selected** (exact match with `Find Duplicates` and `Find Large Files`), and it must follow the show/hide rules configured in the long-press / Toolbar Icons customization settings across Standalone, Tabbed, and Twin Window local/SAF browsers.

### Business Logic and Edge Cases
**Q3.** When scanning a specific folder (e.g. `Download/OldProject`), should the target folder itself be eligible for deletion if empty or if it becomes empty?
**A:** Yes — include the selected target folder itself in the results (checked by default) when scanning a specific folder, while **never** including a storage volume root (e.g. `/storage/emulated/0`).

**Q4.** How should nested empty folder chains (`A/B/C`) be displayed in the preview list?
**A:** Show each empty folder (`A`, `A/B`, `A/B/C`) as an individual selectable row with smart parent/child checkbox synchronization (unchecking a child automatically unchecks its ancestor since the ancestor is no longer empty; checking an ancestor automatically checks its descendants).

### UI and Layout
**Q5.** What should tapping a folder row in the preview list do?
**A:** Tapping a row (or pressing D-pad Select on Android TV) toggles its selection checkbox, with a secondary action (e.g., an open/inspect button or long-press) to open the folder in the browser if the user wants to inspect it.

**Q6.** How should the Empty Folder Cleaner icon be handled?
**A:** Create a new vector icon and register it across the full UFM Icon Customization, Icon Pack Export, and Toolbar Icons system.

### Data and State
**Q7.** Should the cleaner toggles (*Include `.nomedia`-only folders* and *Protect standard top-level Android folders*) be persisted?
**A:** Yes — persist both toggle preferences in SharedPreferences (both defaulting to `true`) and register them in **Settings Backup & Restore**.

## Spec / Plan Impact
The following answers refine [spec.md](file:///F:/Share/UFM/.plans/spec.md) and should be reflected before proceeding:
1. **FR-01 (Storage Analyzer Entry & Drive Switcher):** Clarify that launching from Storage Analyzer opens a new dedicated Empty Folder Cleaner screen that includes a storage/drive selector so users can scan any local storage volume from within the screen.
2. **FR-02 (File Browser Trigger):** Narrow trigger to **single-folder selection only** (removing the "or current directory when no folder is selected" phrasing) and explicitly require respecting Toolbar Icons show/hide rules.
3. **FR-07 (Scan Root Handling):** Resolve the open note — include the selected target folder itself when empty/becoming empty, while never deleting a volume root.
4. **FR-09 (Preview List & Smart Sync):** Explicitly specify displaying each folder's location path, individual rows for nested chains with parent/child checkbox sync, row-tap toggling selection, and a secondary inspect/open action.

*(Note: `.plans/plan.md` does not yet exist for this feature — `/plan` will incorporate all of these clarifications directly.)*

## Confirmed — Ready for `/plan`
All clarification questions have been answered and recorded. Once any desired `spec.md` updates are confirmed, proceed to `/plan` and then `/tasks`.
