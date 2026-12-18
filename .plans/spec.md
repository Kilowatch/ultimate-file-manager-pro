# Specification: Granular List Item Metadata Visibility Options

## Overview
Users want fine-grained control over the metadata displayed beneath folder and file names in browsers (Issue #88). Today, folder subtitles show item count, size, and last modified date together, and file subtitles show size and last modified date together with no way to hide individual fields. This feature introduces five independent visibility toggles—three for folders (item count, size, last modified) and two for files (size, last modified)—so users can tailor list and grid readability on both Mobile and Android TV.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes:** All (Standalone, Tabbed, and Twin Window; both Local/SAF and Network/Cloud storage browsers)

## User Stories
- As a power user browsing crowded directories, I want to hide individual metadata segments (such as item count, size, or last modified date) separately for folders and files so that my file lists stay clean and scannable.
- As a user on a smaller screen or TV, I want to keep size visible on files while hiding folder item counts or dates so that the most useful information fits without truncation.
- As a user switching between view styles, I want my metadata visibility choices to apply consistently across List, Compact, Detailed, and Grid views that show metadata subtitles.
- As a user switching devices or reinstalling, I want my visibility preferences included in Settings Backup & Restore so that I do not have to reconfigure them.
- As an Android TV user navigating with a D-pad, I want every visibility toggle in Settings and in-browser View Options to clearly show focus, checked/selected state, and remain legible when unfocused.

## Functional Requirements
- **FR-01 — Five Independent Toggles:** Provide five separate boolean visibility preferences, each defaulting to **ON** (enabled) to preserve current behavior for existing and new users:
  1. **Folders — Show Item Count** (e.g., `4 items`)
  2. **Folders — Show Size** (e.g., `222 MB`)
  3. **Folders — Show Last Modified** (e.g., `Dec 04, 2026` or `9h ago`)
  4. **Files — Show Size**
  5. **Files — Show Last Modified**
- **FR-02 — Dynamic Separator Formatting:** Metadata segments must be joined cleanly with the existing separator (e.g., `·`) only between **visible** segments. No leading separators, trailing separators, or double separators may appear when one or more segments are hidden.
- **FR-03 — All Metadata Fields Hidden:** When all metadata toggles for a given item type are turned OFF (all 3 off for folders, or both off for files), the metadata subtitle line is hidden completely (collapsed, not leaving blank vertical padding or an empty placeholder line), and the item name aligns cleanly.
- **FR-04 — Consistent View Mode Coverage:** The visibility toggles apply across every browser view mode that displays metadata subtitles (List, Compact, Detailed, Grid, etc.) in both Local/SAF and Network/Cloud browsers.
- **FR-05 — Consistent Container Coverage:** Changes apply identically across Standalone, Tabbed, and Twin Window browser modes.
- **FR-06 — Dual Entry Points to Shared Live-Preview Screen:**
  - Provide a dedicated **List Item Metadata** screen with a **live preview card at the top** showing both a sample Folder row and a sample File row that update instantly as any of the 5 toggles is changed.
  - Open this same screen from both **Display Settings** and the in-browser **View Mode dialog**.
- **FR-07 — Live Immediate Update:** Toggling any option in the in-browser View Options menu updates the visible browser list immediately without requiring a manual refresh or re-navigation. Returning from Display Settings also reflects the updated visibility immediately.
- **FR-08 — Persistence & Backup/Restore:** All five preferences persist across app restarts and are included in Settings Backup & Restore (with missing keys in older backups safely defaulting to ON).
- **FR-09 — Android TV Focus, Selection & Unfocused Readability:**
  - **Focused State:** Every focusable toggle row, control, and button in Settings and View Options on Android TV displays the standard yellow focus highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
  - **Selected / Checked State (Unfocused):** Toggle/checked controls visibly reflect their active ON/OFF selection even when unfocused (using an accent-tinted surface with a bright accent border and crisp white text when selected/checked, respecting the Colorblind Palette) so users can tell both which options are enabled and where D-pad focus is.
  - **Unfocused State (Buttons & Controls):** All unfocused buttons and interactive rows remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons—never dark/grey text on near-transparent dark glass.
- **FR-10 — String Localization Readiness:** All new user-facing labels and descriptions are defined as translatable string resources in English; if any existing English string is modified, its stale key is removed from all non-English translation files.

## Non-Functional Requirements
- **NFR-01 — Rendering Performance:** Evaluating the five toggles and formatting metadata subtitles adds negligible overhead during scrolling; no extra I/O or background recalculation is triggered solely to hide a field.
- **NFR-02 — Backward Compatibility:** Upgrading users retain the exact metadata display they had before until they explicitly disable one or more toggles.
- **NFR-03 — Accessibility:** Content descriptions / screen reader labels remain accurate and do not announce hidden metadata fields or stray separator characters.
- **NFR-04 — Theme & Palette Compliance:** Both Mobile light/dark/OLED themes and Android TV themes (including Colorblind Palette mode) maintain high contrast for metadata text, separators, toggles, and focus states.
- **NFR-05 — No Unnecessary Work When Hidden:** When folder size or item count calculation is disabled visually by the user, the app must not display placeholder loading dots or empty separators for the hidden field.

## Edge Cases & Error States
- **Only One Field Visible:** Showing only item count, only size, or only last modified renders cleanly with zero separators (e.g., `4 items` or `222 MB` or `Dec 04, 2026`).
- **Two Fields Visible (Middle Hidden):** For folders with Size hidden, Item Count and Last Modified join with a single separator (e.g., `4 items · Dec 04, 2026`).
- **Unavailable / Pending Metadata:** If a folder's size or item count is temporarily unknown, unavailable (e.g., certain network/cloud providers or restricted directories), or still loading while that field is enabled, handle it gracefully without leaving dangling separators.
- **Empty Folder:** An empty folder with Item Count enabled continues to show `0 items` (or the existing empty-folder label); with Item Count disabled, that label is hidden.
- **Mixed Directories:** In a directory containing both folders and files, hiding fields on folders must not hide them on files, and vice versa.
- **Twin Window Split Panes:** Updating a visibility toggle from either pane updates metadata visibility consistently without breaking active selection, focus, or pane-to-pane navigation.
- **Older Backup Restore:** Restoring a settings backup created before this feature existed leaves all five toggles at their default ON state without errors.
- **Special/Virtual Entries:** Items without meaningful size or item count (e.g., parent navigation or virtual entries, if applicable) remain unaffected and free of stray separators.
- **Long Text / Marquee / Font Scaling:** With large font scales or narrow panes, remaining visible segments stay readable and truncate/ellipsize cleanly.

## Out of Scope
- Customizing the **order** of metadata segments (e.g., placing date before size).
- Customizing the **separator character** (e.g., replacing `·` with `|` or `/`).
- Changing the **format** of dates (absolute vs. relative) or size units (MB vs. MiB).
- Per-folder or per-storage-account overrides for metadata visibility.
- Adding new metadata fields not already shown (e.g., permissions, owner, MIME type, checksums).
- Changing metadata display inside the Properties / Details dialog or info sheet (those always show full metadata).

## Success Criteria
- [ ] All five toggles (Folder: Item Count, Size, Last Modified; File: Size, Last Modified) exist on a dedicated shared **List Item Metadata** screen with a live Folder + File preview at the top, opened from both Display Settings and the in-browser View Mode dialog, and all five default to ON.
- [ ] Toggling any single option hides or shows only that segment for that item type (folder vs. file) without affecting the other type or other segments.
- [ ] Zero leading, trailing, or double separators appear in any of the 8 folder combinations (2³) or 4 file combinations (2²).
- [ ] Hiding all segments for an item type collapses the subtitle row cleanly with no blank gap.
- [ ] Toggles apply consistently across List, Compact, Detailed, and Grid views that show metadata subtitles, in Local/SAF and Network/Cloud browsers, and across Standalone, Tabbed, and Twin Window modes.
- [ ] Returning from the List Item Metadata screen updates the browser list immediately without manual refresh.
- [ ] All five preferences persist across app restarts and round-trip through Settings Backup & Restore (with older backups defaulting all five to ON).
- [ ] On Android TV, all new Settings and View Options items meet the Focus, Selected/Checked, and Unfocused readability standards (yellow focus fill with dark text/icons, visible accent-tinted checked state when unfocused, frosted glass surface with bright white text/icons when unfocused, respecting Colorblind Palette).
- [ ] Works across all store flavours (Google Play, Amazon, FOSS / F-Droid).
