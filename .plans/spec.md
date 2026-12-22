# Specification: Eliminate Rectangular Corner Shadow Artifacts on Floating Pill Bars

## Overview
On the bottom Floating Quick Action Bar (seen in `images/1.jpeg`), faint rectangular shadow/shading artifacts appear outside the rounded pill ends at the bottom-left and bottom-right corners. The bar's shadow should strictly conform to the rounded pill silhouette with no rectangular bleed or dark corner artifacts behind the curved edges. This fix applies to the Floating Quick Action Bar and any other floating pill-shaped bars that share the same visual defect.

## Platform & Flavour Scope
- **Platforms:** Mobile (and any tablet/landscape layouts using floating pill bars; Android TV is unaffected if it does not display these floating pill bars)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** All (Standalone, Tabbed, and Twin Window), plus other mobile screens displaying the Floating Quick Action Bar (such as Search, Recent Files, Flat View, and Media Gallery)

## User Stories
- As a mobile user selecting files in Light theme, I want the Floating Quick Action Bar's corners to look clean and smoothly rounded without rectangular shadow patches poking out behind the pill ends, so that the UI feels polished and intentional.
- As a user switching between Light, Dark, and AMOLED themes, I want the pill bar's shadow to consistently follow its rounded contour with no visual bleed in any theme.
- As a user browsing across Standalone, Tabbed, Twin Window, and auxiliary list screens (Search, Recent Files, Flat View, Media Gallery), I want every floating pill bar to render with the same clean rounded shadow boundary.

## Functional Requirements
- **FR-01:** The Floating Quick Action Bar MUST NOT display any rectangular shadow, dark shading, or background bleed outside its rounded pill outline at any of its four corners.
- **FR-02:** The Floating Quick Action Bar MUST retain a soft drop shadow that strictly follows the rounded pill contour rather than a rectangular bounding box.
- **FR-03:** The fix MUST apply consistently across every screen and container mode that displays the Floating Quick Action Bar (Standalone File Browser, Standalone Network Browser, Tabbed mode, Twin Window mode, Search, Recent Files, Flat View, and Media Gallery).
- **FR-04:** Any other floating pill-shaped bars in the app that exhibit the same rectangular corner shadow artifact MUST also conform to FR-01 and FR-02.
- **FR-05:** Clean rounded shadow rendering MUST be preserved whether visual effects are enabled or disabled.
- **FR-06:** Clean rounded shadow rendering MUST be preserved during enter/exit animations and scroll-driven auto-hide transitions.
- **FR-07:** Action button hit targets, spacing, icons, labels, border stroke, and lens/highlight interactions within the floating bar MUST remain unchanged.

## Non-Functional Requirements
- **NFR-01 (Visual Consistency):** The rounded shadow appearance must look crisp and free of corner artifacts across all supported themes (Light, Dark, AMOLED) and screen densities/sizes (phone portrait, landscape, and tablet).
- **NFR-02 (Performance):** Fixing the corner shadow artifact must not introduce visible frame drops, jank during scrolling or selection-mode animations, or measurable rendering overhead.
- **NFR-03 (No Regression):** Existing layout positioning, anchor relationships with floating action buttons, and edge-to-edge system bar insets must remain unaffected.

## Edge Cases & Error States
- **Light vs. Dark / AMOLED themes:** Corner artifacts are most obvious against light backgrounds (`images/1.jpeg`), but must also be eliminated in Dark and AMOLED themes where subtle elevation boxes can appear over contrasting content.
- **Content scrolling directly behind the bar:** File thumbnails, highlighted selected rows, or bright/dark list content passing behind the rounded ends must show clean pill clipping with no rectangular shadow halo overlapping the content.
- **Animation states:** While the bar slides in/out during selection changes or auto-hide on scroll, no rectangular shadow frame should briefly flash at the corners.
- **Compact/narrow panes (Twin Window / landscape / split screen):** Tighter horizontal padding or narrower bar widths must still render smoothly rounded shadows with no corner bleed.
- **Visual effects toggled off:** Disabling glass/visual effects must not reintroduce rectangular corner shadows.
- **Android API level variance:** Shadow rendering must follow the pill shape cleanly across supported Android versions without falling back to a clipped rectangular shadow box.

## Out of Scope
- Changing the Floating Quick Action Bar's button set, icons, ordering, or customization options.
- Redesigning the pill's corner radius, height, typography, or color palette.
- Removing the pill's drop shadow entirely (a soft pill-shaped shadow is intentionally retained).
- Modifying non-pill rectangular sheets, dialogs, or toolbars that are unaffected by this defect.

## Success Criteria
- [ ] In `images/1.jpeg`'s scenario (Light theme, 1+ items selected in File Browser), the bottom-left and bottom-right outer corners of the Floating Quick Action Bar show zero rectangular shadow or shading artifacts.
- [ ] A soft shadow remains visible and strictly follows the rounded pill silhouette on all four sides.
- [ ] No rectangular corner shadow artifacts appear in Dark or AMOLED themes either.
- [ ] The same clean rounded shadow is verified across Standalone, Tabbed, Twin Window, Search, Recent Files, Flat View, and Media Gallery screens.
- [ ] Any other floating pill-shaped bars sharing the same rendering defect also show clean pill-conforming shadows.
- [ ] Enter/exit and scroll auto-hide animations show no flickering or rectangular shadow artifacts.
- [ ] Disabling visual effects keeps the corners clean with no rectangular shadow bleed.
