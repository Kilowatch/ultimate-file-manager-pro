# Specification: Configurable Recent Files on Mobile Home Page (Modern Categorized & Custom Canvas)

**Reference:** GitHub Issue #100 — *[Feature] Option to Show up to 5 recent files on the home page* (extended with user-configurable count 1–200, reliable Main Menu refresh fix, and Custom Canvas mode support)

## Overview
Provide an optional, mobile-only home page Recent Files experience that displays a configurable number of recent files (default **5**, customizable from **1** up to **200**) directly on the Main Menu in both **Modern Categorized** mode (as a dedicated **Recent Files** category) and **Custom Canvas** mode (as a movable, resizable bento **Recent Files** card). Each entry displays a preview or thumbnail (with a file-type fallback icon when unavailable or when global thumbnails are off), file name, compact metadata, and a quick tap-to-open action, along with a compact **View all** action to open the full Recent Files screen. The feature is disabled by default—keeping both the category and the canvas card completely hidden until enabled in Settings—and reliably refreshes the list every time the user returns to the Main Menu.

## Platform & Flavour Scope
- **Platforms:** Mobile only (excluded from Android TV)
- **Store Flavours:** All mobile flavours (Google Play, Amazon, FOSS / F-Droid)
- **Main Menu Modes:** Modern Categorized and Custom Canvas on Mobile (hidden in Classic List, Classic Grid, Custom Tile folders, and Picker modes)

## User Stories
- As a mobile UFM user, I want an optional setting to display recent files on the home page so that I can jump back into my latest files with a single tap without opening the full Recent Files screen.
- As a mobile UFM user, I want to customize how many recent files appear on the home page (any custom number from 1 to 200, defaulting to 5) so that I can tailor the section size to my workflow.
- As a mobile UFM user returning to the Main Menu after downloading, creating, editing, or deleting files, I want the recent files list to load reliably and refresh automatically every time I return to the Main Menu so it never gets stuck on "Loading recent files…" or shows stale data.
- As a mobile UFM user using Custom Canvas mode, I want a movable, resizable, and stylable Recent Files bento card that respects the same setting, file count, thumbnails, and tap-to-open behavior as Modern Categorized mode.
- As a mobile UFM user who prefers a minimal home page, I want this feature to be disabled by default and completely hidden in both Modern Categorized and Custom Canvas modes when turned off.

## Functional Requirements

### 1. Settings Toggle, Custom Count & Default State
- **FR-01:** Provide a mobile-only setting toggle in Settings (*"Show recent files on home page"*, mirrored in Recent Files / Storage Indexer settings) that controls whether Recent Files appears on the Main Menu.
- **FR-01a:** Both *"Show recent files on home page"* and *"Number of recent files"* MUST ONLY be visible in Settings (and Storage Indexer settings, and Settings Search results) when **Main Menu Layout** is set to **Modern Categorized** or **Custom Canvas**. When **Main Menu Layout** is set to **Classic List** or **Classic Grid**, both rows (and their dividers) MUST be completely hidden without erasing the user's previously saved preference.
- **FR-02:** The setting MUST be **disabled (`false`) by default** on fresh installs and for existing users upgrading to this version.
- **FR-03:** On Android TV, neither the home page recent files toggle nor its count setting MUST be shown in Settings, and no home page Recent Files category or card MUST appear on the TV Main Menu.
- **FR-04:** Changing the toggle or the configured file count MUST take effect immediately upon returning to the Main Menu (in both Modern Categorized and Custom Canvas modes) without requiring an app restart.
- **FR-05:** If the underlying Recent Files tracking setting is disabled in Settings, keep the home page toggle independent, show a clear helper note in Settings, and display an actionable *"Open settings"* state inside the Main Menu category/card rather than an unexplained empty box.
- **FR-05a:** Provide a mobile-only setting (visible when *"Show recent files on home page"* is enabled) allowing the user to configure the maximum number of recent files displayed on the home page:
  - Default value MUST be **5**.
  - Users MUST be able to enter any custom integer from **1** up to **200** (matching UFM's recent files history limit), aided by quick-select presets.
  - Invalid entries (blank, zero, negative, signed, non-numeric, or above 200) MUST be rejected with a clear inline validation error without overwriting the saved count.
  - The current configured count MUST be displayed clearly in the Settings row subtitle.

### 2. Dedicated Main Menu Category (Mobile — Modern Categorized Mode)
- **FR-06:** Provide a built-in Main Menu category named **Recent Files** in Modern Categorized mode.
- **FR-07:** When the setting is **disabled**, the Recent Files category MUST be completely hidden from the Main Menu (no header, no empty space, no placeholder card).
- **FR-08:** In Classic List and Classic Grid view modes (as well as Custom Tile folders and Picker modes), the home page Recent Files category is not displayed.
- **FR-09:** When enabled in Modern Categorized mode, the Recent Files category MUST appear **immediately below the Storage category by default** (including for existing users with a saved custom category order) and be **expanded by default**.
- **FR-10:** The Recent Files category MUST be collapsible/expandable and reorderable like other built-in Modern Categorized sections (persisting state and order across restarts, preserving its saved slot when hidden, and rejecting regular menu tiles dragged onto it).

### 3. Custom Canvas Mode Integration (Mobile Only)
- **FR-10a:** Support a dedicated **Recent Files** bento card type in Custom Canvas mode:
  - Defaults to full-width `4×2` and supports resizing between `4×2` and `2×2` (2-row minimum height so the header and scrollable list always have comfortable space), moving on the grid, undo/redo, and inheriting the user's Custom Canvas styling (glass opacity, blur, corner radius, border, and contrast/adaptive text mode).
- **FR-10b:** When *"Show recent files on home page"* is **enabled** and the user views Custom Canvas mode, the Recent Files card MUST be displayed automatically (auto-placed if not yet on the canvas, and preserving the user's saved grid position and size thereafter).
- **FR-10c:** When *"Show recent files on home page"* is **disabled**, the Recent Files card MUST be completely hidden from Custom Canvas mode.
- **FR-10d:** Users MUST also be able to add or remove the Recent Files card from Custom Canvas's "Add Card" sheet (and removing it in Edit Mode hides/removes it cleanly; adding it from "Add Card" makes it visible and ensures the feature is active).
- **FR-10e:** Inside the Custom Canvas Recent Files card, display up to the user's configured count (`1`–`200`, default `5`) in a smooth vertical scrollable list with the same thumbnails/fallback icons, file names + metadata, quick tap-to-open action, compact **View all** button, and loading / empty / permission / tracking-disabled states as Modern Categorized mode.
- **FR-10f:** Custom Canvas edit-mode interactions (long-press / edit mode drag, resize, style, delete) MUST continue to work cleanly without conflicting with tapping or scrolling recent file items when not in edit mode.

### 4. Recent Files Content, Presentation & Reliable Refresh
- **FR-11:** Populate both the Modern Categorized category and the Custom Canvas card with up to the user's configured number of recent files (`1`–`200`, default `5`) sourced from UFM's existing Recent Files data source (recently modified local/SAF files), ordered most recent to oldest.
- **FR-12:** Each displayed recent file item MUST show:
  - A **preview or thumbnail** when available for that file type (images, videos, audio cover art, app packages), respecting UFM's global *Show Thumbnails* preference.
  - A **fallback file-type icon** whenever no thumbnail is available, thumbnail decoding fails, or global thumbnails are disabled.
  - The **file name** (cleanly ellipsized if long) and compact metadata (file size and relative modified time).
- **FR-13:** Tapping any recent file item (in either Modern Categorized or Custom Canvas normal mode) MUST perform a **quick tap-to-open action** using UFM's standard file-opening behavior (built-in viewers or external app chooser).
- **FR-14:** Include a compact **View all** action in both Modern Categorized and Custom Canvas Recent Files views that opens the full Recent Files screen, while leaving the existing Recent Files tile in Storage untouched.
- **FR-15 (Reliable Load & Refresh on Main Menu Return):**
  - Opening the Main Menu or returning to the Main Menu from any other screen (Settings, file browser, viewers, external apps) while the feature is enabled MUST reliably start loading and trigger a refresh of the recent files list—never remaining stuck indefinitely on *"Loading recent files…"*.
  - Once loading finishes with 0 files, the UI MUST transition promptly from the loading state to the empty state (or permission/tracking-disabled state as applicable).
  - External file additions, modifications, renames, moves, and deletions MUST update the displayed list promptly and filter out deleted/non-existent files.
- **FR-16:** Tapping a file that was deleted or moved externally just before the tap MUST fail gracefully with a clear user-facing message, remove the stale entry, and refresh the list rather than crashing.

### 5. Empty, Loading & Permission States
- **FR-17:** When enabled and storage access has not yet been granted, display a compact actionable permission prompt inside the category / canvas card so the user can grant access.
- **FR-18:** When enabled, access is granted, and 0 recent files exist, display a compact empty-state message (*"No recent files yet"*).
- **FR-19:** While initially loading with no cached files yet, display a compact loading indicator that always settles cleanly once the query/refresh completes.

## Non-Functional Requirements
- **NFR-01 (Performance & Smooth Scrolling):** Recent files querying, existence checks, and thumbnail decoding MUST run asynchronously off the main thread so both Modern Categorized and Custom Canvas remain silky smooth even with large custom counts (up to 200 items).
- **NFR-02 (Memory & Lifecycle Safety):** Thumbnails MUST be downsampled and bounded in memory, with active loads/observers cancelled cleanly on pause/destroy or when the feature is disabled (zero idle background work when disabled).
- **NFR-03 (UI / Theme Consistency):** Both the Modern Categorized category and the Custom Canvas card MUST conform to UFM's mobile visual design standard across Light Mode, Dark Mode, all app themes, wallpapers/contrast modes, and Colorblind Palette settings.
- **NFR-04 (Localization):** All new user-facing strings (including Custom Canvas card labels) MUST use translatable string resources synchronized across all supported locales.
- **NFR-05 (Backup, Restore & Presets):** The toggle, custom count, category order/expansion, and Custom Canvas Recent Files card layout MUST persist cleanly across restarts, Settings Backup & Restore, and Custom Canvas preset export/import without breaking backward compatibility with older backups or presets.
- **NFR-06 (Privacy & Security):** Respect existing access-tier boundaries (Full Access vs. Limited Access / SAF); never expose inaccessible restricted or vault-encrypted files.

## Edge Cases & Error States
- **Returning from background or another Activity:** Returning to the Main Menu in either Modern Categorized or Custom Canvas mode MUST trigger a fresh load/refresh and never stall on *"Loading recent files…"*.
- **Rapid switching between Modern Categorized, Custom Canvas, Classic List, and Classic Grid:** Recent Files data and observers must stay synchronized with the active mode, stopping cleanly in unsupported modes and showing immediately in Modern Categorized and Custom Canvas.
- **Custom Canvas Edit Mode vs Normal Mode:** In Custom Canvas Edit Mode, tapping or dragging the Recent Files card must select/move/resize/edit it rather than opening files inside it; exiting Edit Mode restores normal item tapping and list scrolling.
- **Custom Canvas nested scrolling:** Scrolling vertically inside the Custom Canvas Recent Files card must feel smooth without fighting the outer canvas scroll view, and hand off cleanly at the top/bottom edges.
- **Fewer files than configured count / empty DB / permission revoked:** Must transition cleanly from loading to the exact matching state without showing stale cached files after permission revocation.
- **File deleted externally before tap / no handler app installed:** Must show a clear message and refresh gracefully without crashing.

## Out of Scope
- Android TV support (strictly Mobile-only).
- Displaying the Recent Files category/card in Classic List, Classic Grid, Custom Tile folders, or Picker modes.
- Exceeding UFM's built-in Recent Files history limit (200 files).
- Tracking or displaying remote network/cloud files (SMB, FTP, SFTP, WebDAV, RClone).
- File management actions (delete, rename, share, multi-select) directly inside the home page Recent Files list beyond quick tap-to-open.

## Success Criteria
- [ ] **Never stuck on loading & refreshes on return:** Enabling the feature and opening or returning to the Main Menu (in both Modern Categorized and Custom Canvas modes) reliably loads and refreshes the recent files list every time—never getting stuck on *"Loading recent files…"*.
- [ ] **Settings visibility gated by Main Menu Layout:** On Mobile, *"Show recent files on home page"* and *"Number of recent files"* appear in Settings (and Storage Indexer) ONLY when Main Menu Layout is **Modern Categorized** or **Custom Canvas**; switching to **Classic List** or **Classic Grid** hides both rows completely (including from Settings Search) without losing the saved preference.
- [ ] **Disabled by default & hidden everywhere:** When OFF, both the Modern Categorized Recent Files category and the Custom Canvas Recent Files card are completely hidden (and neither appears on Android TV).
- [ ] **Custom Canvas card works end-to-end:** When ON in Custom Canvas mode, a resizable/movable/stylable Recent Files bento card appears (and is available in Add Card), displays up to the configured count (`1`–`200`, default `5`) in a smooth scrollable list with thumbnails/fallback icons, tap-to-open, *"View all"*, and empty/permission/tracking-disabled states, and respects Edit Mode vs Normal Mode.
- [ ] **Modern Categorized mode continues working cleanly:** Category appears below Storage by default, expanded by default, collapsible & reorderable, with all existing behaviors preserved.
- [ ] **Quality, Backup, Presets & Localization:** Smooth scrolling with zero main-thread jank, Settings Backup & Restore and Custom Canvas presets preserve configuration cleanly, all new strings are translated, and unit tests + builds pass.
