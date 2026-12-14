# Specification: Multi-Selection File Info Location & Recent Files Details

## Overview
When multiple files stored in different folders are selected in "Recent files" (including its "All" and category tabs) or other multi-location views, the Info/Properties panel currently displays a single file's location as if all selected items live in that one folder. This specification defines accurate multi-location reporting across all multi-selection Info/Properties panels and adds a scrollable per-file details breakdown in Recent Files mode so users can inspect each selected file's name, location, and details.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** Standalone, Tabbed, and Twin Window (plus Recent Files / All Files, Search, and Favorites)

## User Stories
- As a user selecting multiple files in Recent Files (All, Documents, Images, Videos, or Audio tabs), I want the bottom Info dialog to be scrollable and show each selected file's details (filename, location, size, etc.) so that I can see where every selected item is actually stored.
- As a user selecting multiple files from different folders in any multi-selection view (Recent Files, Search, Favorites, or File/Network browsers), I want the summary Location field to clearly indicate when items come from multiple locations instead of misleadingly showing only one item's folder.
- As an Android TV user, I want to scroll and navigate the multi-selection Info dialog using a D-pad with clear focus highlights and readable text in both focused and unfocused states.

## Functional Requirements
- **FR-01 (Multi-Location Summary Detection):** In all multi-selection Info/Properties panels (Recent Files, All Files / media categories, Search, Favorites, and File/Network browsers across Standalone, Tabbed, and Twin Window modes), compare the parent locations of all selected items.
  - If all selected items share the exact same parent directory, display that shared directory path in the summary `Location` row.
  - If selected items reside in two or more distinct parent directories, display `"Multiple Locations"` (localized) in the summary `Location` row instead of a single item's path.
- **FR-02 (Scrollable Bottom Info Dialog in Recent Files Mode):** When viewing the Info/Properties bottom dialog for multiple selected items in Recent Files mode (across All, Documents, Images, Videos, and Audio tabs), the dialog content must be vertically scrollable so that long lists of selected files or long paths never clip or overflow the viewport.
- **FR-03 (Per-File Details List in Recent Files Multi-Selection):** In Recent Files mode when multiple items are selected, the scrollable bottom Info dialog must display a per-item breakdown listing each selected file's details (including its filename, its individual location/path, and its size/type metadata) in addition to the aggregate summary header (`N items selected`, total `Size`, `Contains`, `Type`, `Location`, `Attributes`).
- **FR-04 (Preserve Existing Summary Fields):** Keep `Size`, `Contains`, `Type`, and `Attributes` calculations and display behavior unchanged for multi-selection across all screens.
- **FR-05 (Android TV D-Pad & Readability Compliance):** On Android TV, the scrollable Info/Properties dialog and any focusable items or buttons within it must support smooth D-pad scrolling and navigation, adhering to:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** Visible accent-tinted surface with a 2dp bright accent border and crisp white text (respecting Colorblind Palette).
  - **Unfocused State:** Clearly readable frosted glass surface/outline with bright primary (white) text and icons—never low-contrast dark/grey text on near-transparent backgrounds.

## Non-Functional Requirements
- **NFR-01 (Performance):** Determining distinct locations and rendering per-file details for typical multi-selections (dozens or hundreds of files) must remain responsive without blocking the UI thread.
- **NFR-02 (Localization):** Any new user-facing label (such as `"Multiple Locations"`) must be defined as a translatable string resource, and any modified English strings must follow the project's translation cleanup rule.
- **NFR-03 (Accessibility & Layout):** Long filenames and deep directory paths in the per-file details list must wrap or ellipsize cleanly without overlapping adjacent labels or pushing action buttons off-screen.

## Edge Cases & Error States
- **All Selected Files in Same Folder (in Recent Files):** Summary `Location` shows the shared folder path; the scrollable per-file list still displays each selected file's name and details cleanly.
- **Large Number of Selected Files:** Selecting many files (e.g., 50+ items) in Recent Files must scroll smoothly within the bottom sheet/dialog maximum height without crashing or truncating the dialog header/actions.
- **Missing or Unavailable Path Metadata:** If a selected item lacks a resolvable parent path (e.g., virtual/SAF URI without a standard filesystem path), display a safe fallback label/URI representation rather than crashing or showing an unrelated item's path.
- **Single Item Selected:** Single-file selection continues to show that file's exact location and single-item properties as before.
- **Configuration / Orientation Changes:** Scrolling position and displayed details remain intact or cleanly restored on screen rotation or foldable resize.

## Out of Scope
- Changing how `Size`, `Contains`, `Type`, or `Attributes` (e.g., mixed Read-Only / Read-Write) are aggregated for multi-selection.
- Modifying single-file Info/Properties behavior.
- Adding new actions (copy/move/delete/share) inside the Info/Properties dialog itself.

## Success Criteria
- [ ] Selecting 2 or more files from different folders in Recent Files ("All" or any category tab) displays `"Multiple Locations"` in the summary `Location` row (never a single misleading folder path).
- [ ] In Recent Files multi-selection, the bottom Info dialog is scrollable and displays each selected file with its filename, individual location, and details.
- [ ] Selecting 2 or more files from different folders in Search, Favorites, or File/Network browsers (Standalone, Tabbed, Twin Window) displays `"Multiple Locations"` in the `Location` row.
- [ ] Selecting 2 or more files from the same folder continues to display that shared folder path in the `Location` row.
- [ ] On Android TV, the dialog scrolls via D-pad and all focusable controls meet Focused, Selected/Checked, and Unfocused contrast/readability standards.
