# Specification: Android TV Media Manager Edit Mode Toolbar Overlap Fix

## Overview
On Android TV, entering edit (selection) mode inside the Media Manager causes the selection action toolbar (close/cancel, selected count, Select All, Copy, Move, Rename, Delete, More) to visually overlap directly on top of the category filter chips (Images, Videos, Audio) and view tabs (Images, Albums). When edit mode is active on TV, the normal navigation header, category chips, and view tabs must be hidden so only the selection toolbar is displayed at the top — eliminating all visual overlap, maximizing vertical space for media items, and keeping D-pad focus strictly on selection actions and media content.

## Platform & Flavour Scope
- **Platforms:** Android TV only (all TV boxes, sticks, and smart TVs navigated via D-pad remote). Mobile behavior remains unchanged.
- **Store Flavours:** All store flavours — Google Play, Amazon, and FOSS (F-Droid).
- **Browser Modes (if applicable):** N/A — applies solely to the Media Manager screen on Android TV.

## User Stories
- As an **Android TV user**, I want the top toolbar in the Media Manager to display only the selection actions when I enter edit mode so that buttons and labels never overlap or become unreadable.
- As an **Android TV user**, I want category chips and view tabs to automatically reappear when I exit edit mode so that I can continue browsing other media categories and albums seamlessly.
- As an **Android TV user**, I want D-pad navigation during edit mode to stay cleanly between the selection toolbar actions and the media items without landing on hidden or covered controls.

## Functional Requirements
- **FR-01 (Hide Non-Edit Controls in Edit Mode):** When entering edit (selection) mode in the Media Manager on Android TV, the normal top header bar, category filter chips (Images, Videos, Audio), and view tabs (Images, Albums) must all be hidden so that only the selection toolbar occupies the top area.
- **FR-02 (No Visual Overlap):** The selection toolbar must never overlap the media list/grid content, the search bar, category chips, or view tabs. The media list/grid must begin cleanly directly below the selection toolbar.
- **FR-03 (Restore Controls on Exit):** When exiting edit mode (via the cancel/close button, pressing Back, completing a destructive/move action that clears selection, or deselecting the last item), the normal top header bar, category chips, and view tabs must reappear in the exact state they were in before edit mode started.
- **FR-04 (Album Drill-Down Consistency):** If the user enters edit mode while viewing items inside a specific album (drill-down view), the selection toolbar replaces the top header with no overlap, and exiting edit mode restores the album drill-down header without erroneously revealing the top-level category chips or view tabs.
- **FR-05 (Search Row Consistency):** If the search row is visible when entering edit mode, it must not overlap the selection toolbar or be stranded behind it. It must either remain cleanly positioned below the selection toolbar or be hidden during edit mode and restored when edit mode ends.
- **FR-06 (Android TV Focus, Selection & Unfocused Readability Compliance):**
  - **Focused State:** Every focusable control in the selection toolbar (cancel, Select All, Copy, Move, Rename, Delete, More) and in the restored normal header/chips/tabs must display the standard high-contrast focus highlight (yellow focus fill with dark text/icons, respecting the active Colorblind Palette and leading-edge focus marker when enabled) when focused via D-pad.
  - **Selected / Checked State (Unfocused):** When returning to normal mode, the active category chip and active view tab must visibly indicate their selected state even when unfocused (accent-tinted surface with a bright accent border and crisp white text, respecting the active Colorblind Palette).
  - **Unfocused State:** Every unfocused control in both the selection toolbar and normal header/chips/tabs must remain clearly legible with a visible frosted glass surface/outline and bright primary (white) text and icons — never unreadable dark or low-contrast grey text on a dark background.

## Non-Functional Requirements
- **NFR-01 (Layout Stability & Responsiveness):** Entering and exiting edit mode must transition cleanly with no visual flicker, clipping, or leftover phantom spacing above the media list/grid.
- **NFR-02 (Accessibility):** Hidden controls (normal header, category chips, view tabs) must not be reachable via D-pad navigation or screen readers while edit mode is active.

## Edge Cases & Error States
- Entering edit mode from the main **Images**, **Videos**, or **Audio** items list, from the **Albums** list, and from inside an **Album drill-down** view.
- Entering edit mode via the header Select/Edit button **and** via long-pressing a media item or album with the TV remote.
- Exiting edit mode via **Close (X)** button, remote **Back** button, or after completing/cancelling actions such as **Delete**, **Move**, or **Copy**.
- Entering edit mode while search is active (filtered results) and exiting edit mode afterward — search text and filtered state must be preserved or cleanly restored.
- Single-item vs. multi-item selection (e.g., whether Rename is enabled/disabled or shown/hidden) must continue working normally without disturbing toolbar spacing or alignment.
- Rapidly entering and exiting edit mode multiple times must never leave the category chips or view tabs stuck hidden or duplicated.

## Out of Scope
- Changes to the Mobile Media Manager layout or edit mode behavior.
- Adding, removing, or reordering the actions inside the selection toolbar itself.
- Changes to selection mode behavior outside the Media Manager (e.g., standard file/network browsers).
- Changing the visual design or icons of the category chips or view tabs outside of edit mode compliance.

## Success Criteria
- [ ] Entering edit mode on Android TV hides the normal header, category chips (Images, Videos, Audio), and view tabs (Images, Albums), showing only the selection toolbar at the top with zero overlapping text or icons.
- [ ] The first row of the media list/grid starts cleanly below the selection toolbar with no clipping or overlap.
- [ ] Exiting edit mode restores the normal header and, when not inside an album drill-down, restores the category chips and view tabs with their previously active selections intact.
- [ ] Entering and exiting edit mode inside an album drill-down view never overlaps the header and never mistakenly shows top-level category chips or view tabs on exit.
- [ ] D-pad navigation during edit mode moves cleanly through selection toolbar actions and media items without ever focusing hidden controls.
- [ ] All selection toolbar buttons and restored normal-mode controls comply with the Android TV Focus, Selected/Checked, and Unfocused Readability standards (including Colorblind Palette support).
- [ ] Mobile Media Manager edit mode behavior is completely unchanged.
