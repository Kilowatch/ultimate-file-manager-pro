# Clarifications: Enhanced Tile Customization (Title, Subtitle & Corner Radius)

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Business Logic and Edge Cases
**Q1.** When using "Copy to…" to apply a tile's customization to other tiles, how should custom title/subtitle text be handled?
**A:** Copy style only (colors, visibility toggles, and corner radii) — keep each target tile's own title/subtitle text (`customTitle` and `customSubtitle` preserved on target tiles).

### UI and Layout
**Q2.** In List view, when both title and subtitle are hidden (and there is no progress bar or eject button), how should the remaining icon be aligned?
**A:** Center the icon horizontally inside the card when both title & subtitle are hidden (and no progress/eject button is shown).

**Q3.** If the user leaves Icon Background Color on Default and adjusts the Icon Background Corner Radius slider, what should happen?
**A:** Always round the icon container's corner radius visibly — even when using the default frosted/glass background color.

### TV-Specific & Ranges
**Q4.** Are the proposed corner radius slider ranges right?
**A:** Tile card: `0–40dp` (TV step `2dp`), Icon background: `0–55dp` (TV step `2dp`, full circle on both mobile and TV).

## Spec / Plan Impact
- **Copy To (`StorageBrowserActivity.kt` & `TileCopyTvActivity.kt`):** Update the Copy To save logic so it copies colors + `showTitle` + `showSubtitle` + `tileCornerRadiusDp` + `iconCornerRadiusDp` while preserving each target tile's existing `customTitle` and `customSubtitle`. (No breaking change to `TileColorConfig` schema; just merge when saving targets in Copy To.)
- **Q2, Q3, Q4:** Already match [plan.md](file:///F:/Share/UFM/.plans/plan.md) with no changes needed.

## Confirmed — Ready for /tasks
All questions are answered. Copy To style-only merging will be captured explicitly as a task in `/tasks`. Proceed by running `/tasks`.
