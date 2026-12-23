# Specification: Fix Vertically Stretched Folder Tiles in Grid View

## Overview
In the Local Storage grid view on a tablet (observed on Samsung SM-T575, landscape orientation, app version 2.3.5-FOSS), folder cards stretch vertically to fill almost the entire remaining screen height. This creates a massive empty gap between the folder icon (and badge) and the folder name, places labels at inconsistent vertical positions across cards in the same row, and limits the screen to a single visible row. This specification defines the required compact, consistent card sizing and layout behavior so multiple rows of items fit cleanly on screen.

## Platform & Flavour Scope
- **Platforms:** Mobile (phones and tablets, both portrait and landscape orientations). Android TV is checked only to ensure no regression if shared grid behavior is affected; TV focus/readability standards are included below if any TV grid surface is touched.
- **Store Flavours:** All (Google, Amazon, FOSS / F-Droid — originally reported on FOSS).
- **Browser Modes:** Standalone, Tabbed, and Twin Window (for consistent grid rendering across all browser containers).

## User Stories
- As a tablet or phone user browsing Local Storage in grid view, I want folder and file tiles to have a compact, balanced height so that I can see multiple rows of items on screen at once without excessive empty space.
- As a user scanning a row of folder tiles, I want folder icons, status badges, and folder names to align consistently across every tile in the same row so the grid looks orderly and is easy to scan.
- As a user switching between list view and grid view, rotating my device, or resizing the window (including split-screen or Twin Window), I want grid tiles to keep sensible proportions and never stretch to fill the viewport height.

## Functional Requirements
- **FR-01 — Compact Tile Height:** In grid view, folder and file cards MUST size vertically to fit their content comfortably (icon, optional badge, title, and optional metadata lines) with balanced, compact padding rather than expanding to fill the available viewport height.
- **FR-02 — Multiple Visible Rows:** On a typical tablet landscape screen (such as an 8-inch display in 5-column grid view), multiple complete rows of folder tiles MUST fit simultaneously in the viewport without vertical stretching.
- **FR-03 — Consistent Vertical Alignment:** Within each grid row, the icon, corner/status badge (e.g., lightning/favorite/shortcut badge), and primary folder/file name label MUST start at consistent vertical positions across all cards in the same row, regardless of name length or whether secondary metadata is empty or populated.
- **FR-04 — Consistent Tile Proportions Across Grid Variants:** All grid display modes and densities (e.g., small/medium/large grid sizes, if applicable) and both folder and file items MUST exhibit compact vertical heights without large empty gaps between the icon area and the text area.
- **FR-05 — Responsive Across Orientations & Widths:** Tile heights MUST remain compact and proportional across portrait and landscape orientations, phone and tablet screen widths, and narrowed panes (such as Twin Window mode).
- **FR-06 — Preserve Existing Visual Elements:** Folder icons, status badges, selection states, truncation/wrapping of long folder names, and any displayed metadata (such as item count or modified date) MUST continue to display legibly without clipping or overlapping.
- **FR-07 — Scope Check (Other Storage Views):** Grid tiles in other storage locations that share the same grid experience (e.g., SD card, SAF, Network/Cloud browsers) SHOULD also remain free of vertical stretching.
- **FR-08 — Android TV Compliance (If Shared Surface Is Touched):** If any Android TV grid tile layout is affected by the fix, it MUST preserve:
  - **Focused State:** Standard yellow focus background highlight (respecting Colorblind Palette focus fill and leading-edge marker) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** Visible accent-tinted surface and 2dp bright accent border with crisp white text (respecting Colorblind Palette).
  - **Unfocused State:** Readable frosted glass surface/outline with bright primary (white) text and icons — never dark/low-contrast text on transparent dark glass.

## Non-Functional Requirements
- **NFR-01 — Visual Consistency:** Padding, spacing between icon and label, and corner rounding MUST remain consistent with the app's existing dark/light theme styling.
- **NFR-02 — Performance:** Scrolling large folders in grid view MUST remain smooth with no layout thrashing or visible height jumping as items recycle during scroll.
- **NFR-03 — Localization:** Long and non-Latin folder names (e.g., Cyrillic as seen in the report) MUST wrap or ellipsize cleanly without causing sibling cards to stretch disproportionately or misalign.

## Edge Cases & Error States
- Folder with a very short single-word name vs. a very long multi-line or non-Latin name sitting side by side in the same row.
- Very small item count (e.g., 1–5 folders on a tall or wide screen) — cards MUST NOT stretch to fill the remaining empty viewport height.
- Empty/missing optional metadata (e.g., subtitle hidden or blank on some items) — labels MUST NOT shift vertically to inconsistent positions inside the card.
- Landscape tablet with high column count (5+ columns) and relatively narrow card width.
- Portrait phone with fewer columns (2–3 columns).
- Twin Window mode where each pane is half the screen width.
- Multi-select mode with checkboxes/selection highlights visible on grid tiles.
- Dynamic configuration changes (rotating between portrait and landscape while viewing the grid).

## Out of Scope
- Changing the number of grid columns / span count logic (unless strictly required to prevent stretching — column count remains as currently configured).
- Redesigning folder icons, badges, theme colors, or typography.
- Changing list view layout or behavior.
- Adding new grid sorting, filtering, or view-mode features.

## Success Criteria
- [ ] In Local Storage grid view on a tablet in landscape (e.g., Samsung SM-T575 proportions, 5 columns), folder tiles have a compact height with no large empty gap between the folder icon and the folder name.
- [ ] Multiple rows of folder tiles are visible simultaneously on screen in landscape tablet view instead of a single full-height row.
- [ ] Folder icons, badges, and folder names align consistently at the same vertical positions across all cards in the same row.
- [ ] Both folder and file tiles remain compact when a directory contains only a single row of items (no stretching to fill empty space).
- [ ] Grid layout behaves correctly across Standalone, Tabbed, and Twin Window modes, and in both portrait and landscape orientations.
- [ ] Long/non-Latin folder names and optional metadata render cleanly without clipping, overlap, or sibling distortion.
- [ ] No regression to Android TV D-pad focus, selected/checked, or unfocused readability standards on any touched shared layout.
