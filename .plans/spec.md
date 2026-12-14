# Specification: Consolidate Image Information Entry Points in Media Viewers

## Overview
Currently, users viewing an image in the Image Viewer or Slideshow have up to four redundant ways to open image/file information: the top toolbar Info icon, the Overflow menu's Info item, the Tools sheet's Image Info item, and the Tools sheet's Properties item. This change consolidates image information access into a single, clear entry point in the viewers while keeping file Properties intact everywhere else in the app.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to Image Viewer and Slideshow only; File Browser and Network Browser container modes are unchanged)

## User Stories
- As a user viewing an image on Mobile or Android TV, I want a single, obvious way to view image information so that menus and tool sheets are uncluttered and consistent.
- As a user browsing files in the file manager, I want the Properties option to remain available in browser toolbars and context menus so that my existing file-management workflows are unaffected.

## Functional Requirements
- **FR-01 (Image Viewer Single Entry Point):** In the Image Viewer (Mobile and Android TV), the top toolbar Info icon must be the sole entry point for opening the Image Info dialog.
- **FR-02 (Slideshow Single Entry Point):** In the Slideshow viewer (Mobile and Android TV), image information must also be consolidated to a single entry point (top toolbar Info icon matching the Image Viewer) for viewing image details.
- **FR-03 (Remove Redundant Viewer Entries):** Remove the Info item from the viewer Overflow menu (Image Viewer and Slideshow) and remove both the "Image Info" and "Properties" items from the viewer Tools sheet.
- **FR-04 (Preserve Properties Elsewhere):** File Properties must remain available in all non-viewer contexts (e.g., Local/Network File Browsers, Selection Tools, Quick Action Bars, and context menus).
- **FR-05 (Image Info Dialog Content):** Opening image information via the single entry point must continue to display all existing image metadata (dimensions, file size, EXIF/camera details, path, etc.) for local, SAF, and network-cached images.
- **FR-06 (Android TV Focus & Readability):** On Android TV, the top toolbar Info button and any updated header/overflow/tools controls must comply with the Android TV Focus & Button Readability Standard:
  - **Focused State:** Displays the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
  - **Selected / Checked State (Unfocused):** Any selectable or toggleable control in the viewer header/controls visibly highlights its active selection even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text/icons, respecting Colorblind Palette).
  - **Unfocused State:** Every unfocused TV button and control remains clearly readable with a visible frosted glass surface/outline and bright primary (white) text/icons — never static dark or low-contrast grey text/icons on a near-transparent dark background.

## Non-Functional Requirements
- **NFR-01 (D-pad Navigation Continuity):** Removing the redundant menu/tool items must not break D-pad focus traversal or leave dead focus targets in the Image Viewer or Slideshow on Android TV.
- **NFR-02 (Accessibility):** The remaining Info icon must retain a clear content description / accessibility label on both Mobile and Android TV.
- **NFR-03 (Translation Hygiene):** If any existing English string resources are modified, obsolete translations for those keys must be cleaned up across all non-English locales.

## Edge Cases & Error States
- **Slideshow Video Items:** When Slideshow is displaying a video rather than an image, the info action should only be shown or enabled when applicable to image/media info without crashing or showing empty/broken state.
- **Network / SAF / Read-Only Images:** Opening image info for network-cached or SAF-backed images must continue to resolve metadata gracefully without assuming direct local file paths.
- **Small Screens / TV Overscan:** Adding or retaining the Info icon in the Slideshow header must not cause title truncation regressions or overlap with existing header controls (Play/Pause, Delete, Overflow).

## Out of Scope
- Removing or modifying "Properties" or "Info" actions in the File Browser, Network Browser, Tabbed Browser, Twin Window, or Archive/Document viewers.
- Redesigning the Image Info dialog layout or changing what EXIF/metadata fields are extracted.
- Modifying EXIF privacy stripping or EXIF tools features.

## Success Criteria
- [ ] In Image Viewer (Mobile & Android TV), only one method (top toolbar Info icon) exists to view image information.
- [ ] In Slideshow (Mobile & Android TV), only one method (top toolbar Info icon) exists to view image information.
- [ ] Overflow menu in Image Viewer and Slideshow no longer contains an Info item.
- [ ] Viewer Tools sheet no longer contains "Image Info" or "Properties" items.
- [ ] "Properties" remains present and functional in all non-viewer browser screens.
- [ ] On Android TV, D-pad focus moves cleanly through the Image Viewer and Slideshow header, Overflow menu, and Tools sheet, with Focused, Selected/Checked, and Unfocused states meeting contrast and readability standards.
