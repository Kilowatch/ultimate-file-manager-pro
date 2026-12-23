# Clarifications: Fix Vertically Stretched Folder Tiles in Grid View

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### UI and Layout
**Q1.** When sibling folder cards in the same grid row have different name lengths (1 line vs. 2+ lines), how should card height behave?
**A:** Reserve a fixed 2-line height on `txtFileName` so every card in a row has identical outer bottom height.
- Implementation note: In `item_file_grid.xml`, set `android:minLines="2"` and `android:gravity="top|center_horizontal"` on `txtFileName` so single-line names stay anchored at the exact same vertical offset right below the icon as multi-line names, while keeping identical bottom edges across cards in a row. When the user explicitly selects a 1-line truncation mode (`MODE_TRUNCATE` / `MODE_TRUNCATE_MIDDLE`), `minLines` should match `1` (i.e., `minLines = textView.maxLines.coerceAtMost(2)` or `minLines = 2` for default/multi-line modes) so truncation mode stays compact.

**Q2.** Should the grid tile icon/thumbnail area stay a 1:1 square or become shorter vertically?
**A:** Keep the 1:1 square icon/thumbnail area and remove the vertical gap below it.

### Scope
**Q3.** Which grid surfaces should receive the fix?
**A:** Apply to both Below & Overlay grid layouts (`item_file_grid.xml`, `item_file_grid_overlay.xml`) and both `FileAdapter.kt` & `NetworkFileAdapter.kt` (Standalone, Tabbed, Twin Window).

## Spec / Plan Impact
- **`.plans/spec.md`:** Consistent with all existing FRs (`FR-01`–`FR-08`); no contradiction.
- **`.plans/plan.md`:** Updated `item_file_grid.xml` details (and `FileAdapter.kt` / `NetworkFileAdapter.kt` notes) to reflect **Q1** (`android:minLines="2"` and `android:gravity="top|center_horizontal"` on `txtFileName`, keeping `minLines` aligned when `maxLines == 1`).

## Confirmed — Ready for `/tasks`
All clarification questions are answered and reflected in `.plans/plan.md`.
