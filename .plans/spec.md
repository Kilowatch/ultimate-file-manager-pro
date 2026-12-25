# Specification: Hide Storage Location Dropdown When Only One Location Exists

**Source Issue:** https://github.com/Kilowatch/ultimate-file-manager-pro/issues/104

## Overview
When a user's device has only a single accessible storage location (such as Internal Storage with no SD card, USB drive, or additional SAF storage configured), displaying an interactive storage location selector dropdown adds unnecessary visual clutter and a dead-end interaction. This specification defines automatic visibility management for storage location dropdowns across Media Gallery, Storage Analyzer, and Empty Folder Cleaner so the dropdown is hidden completely when only one location is available and appears immediately whenever two or more locations exist.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to standalone tool screens: Media Gallery, Storage Analyzer, and Empty Folder Cleaner)

## User Stories
- As a mobile user with only Internal Storage, I want the storage location dropdown in Media Gallery, Storage Analyzer, and Empty Folder Cleaner to be hidden automatically so that the screen feels cleaner and reclaims vertical/header space without a redundant single-item selector.
- As an Android TV user navigating with a D-pad, I want the storage location dropdown to be hidden and skipped in focus traversal when only one storage location exists so that I do not have to step past a useless control.
- As a power user who connects a USB drive or SD card (or configures an additional SAF storage location), I want the storage location dropdown to appear immediately when a second storage location becomes available — even while the screen is already open — so that I can switch locations without restarting the screen.
- As a user who ejects or disconnects an external drive while a screen is open, I want the dropdown to hide automatically when the count drops back to one location and seamlessly fall back to the remaining storage location without crashing or showing stale data.

## Functional Requirements
- **FR-01 — Scope of Affected Screens:** Apply automatic single-location dropdown hiding across all three storage-location dropdown screens on both Mobile and Android TV:
  1. **Media Gallery** (storage location selector)
  2. **Storage Analyzer** (drive/storage location selector)
  3. **Empty Folder Cleaner** (drive/storage location selector when operating in Drive Mode)
- **FR-02 — Visibility Threshold (Single vs. Multiple Locations):**
  - When **zero or one** distinct accessible storage location exists, hide the entire storage location dropdown and its wrapper container completely (reclaiming layout space; no empty gap or placeholder box left behind).
  - When **two or more** distinct accessible storage locations exist, show the storage location dropdown with all available locations (including any aggregate option such as "All Local Storages" in Media Gallery where applicable).
- **FR-03 — Automatic Active Selection When Hidden:** When only one storage location exists and the dropdown is hidden, that sole storage location must still be automatically selected as the active target so that media loading, storage analysis, or empty folder scanning runs normally without user intervention.
- **FR-04 — Live Storage Mount / Unmount Detection:** While any of the three screens is open and active, detect storage media changes in real time (e.g., USB drive or SD card mounted, unmounted, ejected, or removed):
  - If a newly available location increases the distinct accessible storage count from 1 to 2+, immediately reveal the storage location dropdown and populate it with the updated list while preserving the user's currently selected location.
  - If a removed/unmounted location reduces the distinct accessible storage count to 1, immediately hide the storage location dropdown. If the removed location was the active selection, automatically fall back to the remaining available location and refresh the screen's content accordingly.
- **FR-05 — Refresh on Screen Resume:** Whenever any of the three screens returns to the foreground (e.g., after the user grants/revokes a SAF storage location or mounts/unmounts storage while in another screen or app), re-evaluate the available storage locations and update the dropdown visibility and options accordingly:
  - Preserve the current selection if it is still available and avoid unnecessary full reloads/rescans when the location list and active selection have not changed.
  - Fall back cleanly to the remaining location and refresh content if the previously selected location is no longer available.
- **FR-06 — Preserve Existing Mode-Specific Behavior:**
  - In **Empty Folder Cleaner**, when launched in **Folder Mode** (targeting a specific folder rather than a full drive), the drive selector must remain hidden regardless of how many storage locations exist.
  - In **Media Gallery** on Android TV, when asynchronous discovery finds additional USB storage locations after initial screen load, the dropdown must transition smoothly from hidden to visible as soon as the total distinct storage count reaches 2 or more.
- **FR-07 — Android TV D-pad Focus & Readability Compliance:**
  - **When Hidden:** The hidden dropdown must not be focusable and must not break D-pad focus navigation chains; adjacent focusable controls must remain cleanly reachable via D-pad up/down/left/right navigation. If the dropdown currently holds D-pad focus at the moment it becomes hidden (e.g., due to live unmount), focus must move gracefully to a valid visible control on screen rather than being lost.
  - **Focused State (When Visible):** When visible and focused via D-pad, the storage dropdown and its dropdown items must display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused, When Visible):** When the dropdown list is open or displaying an active selection, the currently selected option must remain clearly distinguishable even when unfocused (using an accent-tinted surface and visible accent border with crisp white text, respecting the active Colorblind Palette) so the user can distinguish the active selection from D-pad focus.
  - **Unfocused State (When Visible):** When visible and unfocused, the storage dropdown must remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons — never unreadable dark/grey text on a near-transparent dark background.

## Non-Functional Requirements
- **NFR-01 — No UI Jank or Main-Thread Blocking:** Storage enumeration and live mount/unmount re-checks must not block the UI thread or cause perceptible frame drops when opening, resuming, or using any of the three screens.
- **NFR-02 — Clean Lifecycle Management:** Any live storage-change listeners or receivers registered while a screen is active must be cleanly unregistered when the screen is stopped/destroyed to prevent memory leaks or callbacks after destruction.
- **NFR-03 — No Redundant Reloads:** Re-evaluating storage availability on resume or receiving a duplicate mount/unmount signal when the effective location list has not changed must not trigger redundant scans, analyses, or media reloads.
- **NFR-04 — Accessibility:** When hidden, the dropdown and its container must be completely excluded from accessibility/screen-reader traversal; when visible, existing accessible labels and descriptions must remain intact.
- **NFR-05 — Consistent Layout Polish:** Hiding the dropdown must not cause clipped text, overlapping controls, broken constraints, or awkward empty margins on either Mobile (portrait and landscape) or Android TV layouts.

## Edge Cases & Error States
- **Open Dropdown Dismissed on Unmount:** If the user has the storage dropdown popup open when an external drive is unmounted and the count drops to 1, the popup must be dismissed cleanly before/as the dropdown is hidden, without crashing or leaving an orphaned popup window.
- **Active Scan / Analysis on Unmounted Drive:** If a scan (Empty Folder Cleaner), analysis (Storage Analyzer), or media load (Media Gallery) is in progress on an external drive that gets unmounted, the in-flight operation for the removed drive must be cancelled cleanly before falling back to the remaining storage location.
- **Rapid Mount / Unmount Flapping:** Multiple rapid storage-state broadcasts in quick succession (e.g., flaky USB connection or system emitting multiple mount events) must be handled gracefully without duplicate entries, duplicate scans, or race conditions.
- **Zero Accessible Storage Locations:** If storage permissions are revoked or no readable storage is found (0 locations), the dropdown remains hidden and each screen continues to display its existing permission/empty-storage error state.
- **SAF Location Added or Revoked (Empty Folder Cleaner):** Adding a SAF location while only Internal Storage exists increases the count from 1 to 2 and shows the dropdown on resume; revoking the last SAF permission when no other external drives exist reduces the count to 1 and hides the dropdown on resume.
- **Configuration Change / Rotation (Mobile):** Rotating the device or triggering a configuration change preserves the correct visibility state and active storage selection without flickering the dropdown into view briefly when only 1 location exists.
- **Aggregate Option Counting (Media Gallery):** In Media Gallery, "All Local Storages" is only added when 2 or more distinct physical/local storage locations exist; it must never count as a second location on its own to force the dropdown visible when only 1 physical storage exists.

## Out of Scope
- **Search Screen:** Excluded because its location selector also provides the "Choose specific folder" action even when only one storage drive exists.
- **Read-Only Storage Label Replacement:** Replacing the hidden dropdown with a static read-only storage badge/label is explicitly excluded; the dropdown is hidden completely to reclaim space.
- **Other Non-Storage Dropdowns:** Filter dropdowns, sort dropdowns, settings dropdowns, segment-count dropdowns, and device-pairing dropdowns are out of scope.
- **Main Menu Storage Tiles / File Browser Storage Switching:** This specification applies only to the storage location selector dropdowns in Media Gallery, Storage Analyzer, and Empty Folder Cleaner.

## Success Criteria
- [ ] On a Mobile device with only 1 storage location, the storage location dropdown (and its container) is completely hidden with no empty gap in Media Gallery, Storage Analyzer, and Empty Folder Cleaner (Drive Mode), and each screen automatically loads/scans the sole storage location.
- [ ] On an Android TV device with only 1 storage location, the storage location dropdown is completely hidden and skipped cleanly during D-pad navigation in Media Gallery, Storage Analyzer, and Empty Folder Cleaner (Drive Mode).
- [ ] On both Mobile and Android TV with 2 or more storage locations, the storage location dropdown is visible, populated with all available locations, and switches locations normally across all three screens.
- [ ] Connecting/mounting a second storage location (e.g., USB drive or SD card) while any of the three screens is open causes the dropdown to appear immediately without restarting the screen, preserving the current selection.
- [ ] Disconnecting/unmounting a storage location while any of the three screens is open (reducing count to 1) immediately hides the dropdown, dismisses any open dropdown popup, moves TV D-pad focus safely if needed, and falls back cleanly to the remaining storage location if the removed drive was active.
- [ ] Adding or removing a SAF location and returning to Empty Folder Cleaner updates dropdown visibility accurately on resume without redundant rescans when unchanged.
- [ ] In Empty Folder Cleaner Folder Mode, the drive picker remains hidden regardless of the number of storage locations.
- [ ] On Android TV when the dropdown is visible, Focused (yellow highlight / Colorblind Palette + dark text/icons), Selected/Checked (accent-tinted surface + 2dp accent border + white text when unfocused), and Unfocused (frosted glass surface/outline + bright white text/icons) states all conform to the Android TV Focus & Button Readability Standard.
- [ ] No crashes, memory leaks, main-thread jank, or broken layouts occur across Mobile (portrait/landscape), Android TV, and all store flavours (Google Play, Amazon, FOSS / F-Droid).
