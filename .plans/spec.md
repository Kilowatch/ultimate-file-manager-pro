# Specification: Media Gallery (Two-Tab Items & Albums View)

## Overview
Add a dedicated **Media Gallery** screen accessible from a single **Media Gallery** tile under the **Organize** section of the Main Menu. Inside **Media Gallery**, users can browse **Images**, **Videos**, and **Audio** with a two-tab gallery experience inspired by InShot File Manager:
1. A chronological **Items** tab (labeled **Images**, **Videos**, or **Audio** to match the active category) with day-level date headers.
2. A folder-based **Albums** tab displaying a gallery-like grid of containing folders with cover thumbnails, folder names, and localized item counts.

Users can switch between **Images**, **Videos**, and **Audio**, switch between **Items** and **Albums** (tapping or horizontal swipe on mobile; tap/D-pad on Android TV), search within the active tab, toggle directly between List and Grid layouts, and drill into any album to view only that folder's matching media items.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (standalone dedicated **Media Gallery** screen launched from the **Organize** section of the Main Menu)

## User Stories
- As a mobile or TV user, I want a **Media Gallery** tile under the **Organize** section of the Main Menu so that I can jump straight into my photos, videos, and audio files.
- As a user inside **Media Gallery**, I want to switch between **Images**, **Videos**, and **Audio** and see two tabs — a chronological list/grid tab and an **Albums** tab — so that I can find recent media immediately or browse by folder (e.g., Camera, Screenshots, WhatsApp Images, Downloads).
- As a user in the **Items** tab, I want items grouped under date headers (e.g., `21/12/26`, `20/12/26`) showing thumbnail, filename, date, and file size, so that I can quickly scan media by when it was created or modified.
- As a user in the **Albums** tab, I want to see each folder that contains matching media displayed as a card with a cover thumbnail, folder name, and item count (e.g., `7 photos`, `26 photos`, `1 video`, `12 audio files`), sorted most recently updated first.
- As a user tapping an album card, I want to view only the matching category items inside that folder, with Back returning me to the **Albums** tab at the scroll position I left.
- As a user in either tab, I want to search by filename or folder name and use a 1-tap header toggle between List and Grid layouts.
- As a mobile user, I want to swipe horizontally between the **Items** and **Albums** tabs.
- As a mobile or TV user, I want to pick which **local storage** to browse (Internal Storage, SD card, USB drive, etc.) inside **Media Gallery**, and have **Media Gallery** still work even when indexing has not run yet.
- As a user inside **Media Gallery**, I want full **Edit Mode** (multi-selection, Select All, Tools FAB, Floating Quick Action Bar, Copy/Move/Delete/Rename/Share/Compress/Vault/Favorite/Media tools/Properties) to work just like normal local browsing.
- As an Android TV user, I want clear D-pad focus highlights, visible active-tab and active-category indicators when unfocused, and readable unfocused buttons/controls.

## Functional Requirements
- **FR-01 — Main Menu Entry Point (Organize Section):**
  - Add a single **Media Gallery** tile under the **Organize** section of the Main Menu.
  - Tile is hideable/reorderable like other feature tiles and can be placed inside custom tiles.
  - `StorageAnalyzerActivity` continues launching `FileBrowserActivity` as before (unchanged).
- **FR-01b — Local Storage Selector:**
  - Inside **Media Gallery**, provide a storage selector allowing users to pick among all mounted local storages (Internal Storage, SD card, USB OTG drives, plus TV USB fallback mounts when present) or **All Local Storages**.
  - Defaults to primary Internal Storage (or the last selected local storage).
  - Switching storage immediately refreshes the active **Items** and **Albums** tabs for the selected volume.
  - Works both **with** the Room file index (fast SQL queries) and **without** indexing (automatic background filesystem walk fallback).
- **FR-02 — Media Category Selector (Images / Videos / Audio):**
  - Inside **Media Gallery**, provide a clear selector allowing users to switch between **Images** (default), **Videos**, and **Audio**.
  - Switching the category updates both the **Items** tab (label and content) and the **Albums** tab (grouping, cover thumbnails, and pluralized counts).
- **FR-03 — Two-Tab View & Navigation:**
  - Directly below the header/category selector, display two tabs:
    - Tab 1 (default): Named for the active category (**Images**, **Videos**, or **Audio**).
    - Tab 2: **Albums**.
  - **Mobile:** Users can switch tabs by tapping the tab or swiping horizontally between pages.
  - **Android TV:** Users switch tabs using D-pad navigation (no swipe gesture required).
- **FR-04 — Chronological Items Tab (Tab 1):**
  - Displays all matching media items on local device storage sorted newest-first.
  - Groups items under day-level date section headers formatted consistently with the user's locale/date format (e.g., `21/12/26`).
  - In **List** layout, each row shows a preview thumbnail (or media-type artwork placeholder), filename, date, and file size.
  - In **Grid** layout, items are displayed in a responsive multi-column thumbnail grid (with full-width day headers).
  - Tapping an item opens/plays it via the app's standard file/media opening flow.
- **FR-05 — Folder-Based Albums Tab (Tab 2):**
  - Groups all matching media items by their immediate containing folder for **Images**, **Videos**, and **Audio**.
  - Default sort order: most recently updated first (`latestModified DESC`), tie-broken alphabetically by folder name (A–Z).
  - Displays albums in a gallery-like multi-column grid by default (e.g., 3 columns on phone portrait; responsive column count on tablets/landscape/Android TV).
  - Each album card displays:
    - Rounded square cover thumbnail (from the most recent item in that folder, or a clean category placeholder/audio artwork when no image thumbnail is available).
    - Folder name (single-line, ellipsized when long).
    - Localized item count label matching the category and proper singular/plural forms (e.g., `1 photo` / `7 photos`, `1 video` / `12 videos`, `1 audio file` / `5 audio files`).
- **FR-06 — Album Drill-Down Navigation:**
  - Tapping/selecting an album card opens a filtered view showing only the matching category items contained in that folder (same media-only list/grid experience, with the folder name shown as the screen title).
  - Pressing Back (header button or system Back) returns directly to the **Albums** tab without losing tab selection or scroll position.
- **FR-07 — Header Search:**
  - A search action in the top header filters the currently active tab:
    - On the **Items** tab, filters media items by filename.
    - On the **Albums** tab, filters albums by folder name.
    - Inside an opened album, filters that album's media items by filename.
  - Clearing search restores the full list for the current tab or album.
- **FR-08 — Direct 1-Tap List / Grid View Toggle:**
  - The top header includes a direct 1-tap toggle button switching between **List** and **Grid** layouts.
  - The icon reflects the alternative layout (grid icon while viewing a list, list icon while viewing a grid).
  - In **Albums**, toggling to List displays album rows with thumbnail, folder name, and item count.
- **FR-09 — Audio & Video Parity:**
  - **Videos** and **Audio** follow the exact same two-tab structure, folder-based grouping, album drill-down, search, and list/grid toggle as **Images**.
  - For **Audio** files without embedded album art, display a clean, consistent audio placeholder icon in both the Items tab and as an album cover fallback.
  - For **Videos**, show a video frame thumbnail (with a subtle play indicator if available) or a clean video placeholder when unavailable.
- **FR-09b — Full Edit Mode (Selection Mode, Tools FAB & Floating Quick Action Bar):**
  - **Media Gallery** supports the full local browsing **Edit Mode** experience on **Items**, inside an **opened Album**, and when selecting albums:
    - Entering selection mode via long-press (or **Select** / menu button on TV) displays the contextual selection header with close button, selected count, and **Select All**.
    - Displays the **Tools FAB** and **Floating Quick Action Bar** honoring the user's `ToolbarIconsPreferenceManager` visibility configuration.
    - Supports all normal local file operations: Copy, Move, Paste (when clipboard has files), Delete (respecting Recycle Bin preference), Rename, Batch Rename, Share, Open With, Compress, Extract (if applicable), Add/Remove Favorite, Encrypt to Vault, Media Tools, Properties, and Create/Organize actions where applicable.
    - On the **Albums** tab, selecting one or more albums resolves the target files/folders cleanly for batch operations.
    - Completing any mutating operation (delete, move, rename, copy/paste, vault encrypt) immediately refreshes both **Items** and **Albums** (updating counts, cover thumbnails, and removing empty albums).
    - Pressing Back while in Edit Mode exits Edit Mode before closing an album, clearing search, or leaving **Media Gallery**.
- **FR-10 — Android TV Focus & Button Readability Compliance:**
  - **Focused State:** Every focusable item on Android TV (category chips, tab items, header icon buttons, media rows/tiles, album cards, search controls) displays the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
  - **Selected / Checked State (Unfocused):** Both the active category (**Images** / **Videos** / **Audio**) and the active tab (Category tab vs. **Albums**) visibly highlight their active selection even when D-pad focus moves into the content grid/list below (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette), so users can always tell what is selected and where D-pad focus currently is.
  - **Unfocused State (Buttons & Controls):** Every unfocused TV button, chip, tab label, and header control remains clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons — never static dark/black or low-contrast greyish text on a near-transparent dark background.
- **FR-11 — Existing Screens Unchanged:**
  - `StorageAnalyzerActivity`, `FileBrowserActivity`, `FileBrowserFragment`, `TabbedBrowserActivity`, and Twin Window mode remain completely unchanged.

## Non-Functional Requirements
- **NFR-01 — Performance:** Switching between **Items** and **Albums** tabs is instant once the category loads, with no re-scanning of storage. Thumbnail loading is asynchronous and smooth during fast scrolling.
- **NFR-02 — Memory & Scrolling:** Large media libraries (thousands of photos/videos/audio files) scroll smoothly without excessive memory usage or UI stalls.
- **NFR-03 — Localization & Pluralization:** All tile labels, tab labels, empty-state messages, search hints, and singular/plural item count strings are translatable string resources (no hardcoded English strings).
- **NFR-04 — Theme & Accessibility:** Supports light/dark/glass themes, dynamic font scaling, content descriptions for screen readers on thumbnails, tabs, and header icons, and the Colorblind Palette on Android TV.
- **NFR-05 — Consistent Empty & Loading States:** Shows clear loading progress during initial scan and friendly, localized empty states when no matching media exists or when a search yields no results.

## Edge Cases & Error States
- **Empty library / no matching media:** Both tabs show a clear empty state message for the active category.
- **No search matches:** Shows a "no results" empty state with an easy way to clear the search.
- **Root-level files:** Media files located directly at the root of storage (no parent subfolder name) are grouped under a sensible label (e.g., `Internal Storage`) rather than a blank album name.
- **Missing or corrupted media files:** Unreadable thumbnails gracefully fall back to the appropriate category placeholder icon without crashing or blocking the grid.
- **Very long folder or file names:** Text truncates cleanly with ellipsis without clipping item counts or breaking card alignment.
- **Hidden / `.nomedia` folders:** Honors the user's existing hidden-files visibility setting consistently across both tabs.
- **Permission missing or revoked:** Handles missing storage/media permissions gracefully with an informative empty/action state.
- **Orientation change / screen resize / split-screen:** Preserves active category, active tab, search query, layout mode (list/grid), and open album state.
- **Android TV back & D-pad navigation:** Pressing Back from inside an album returns to **Albums**; pressing D-pad Up from the top row of items/albums moves focus cleanly to the tab bar; tab focus never gets trapped off-screen.
- **Multi-select / Edit Mode + Swipe conflict:** While Edit Mode is active on Mobile, disable horizontal swipe between tabs so selection gestures never accidentally change tabs.
- **Recycle bin exclusion:** Excludes files inside `.UFM_Recyclebin`.

## Out of Scope
- Modifying `StorageAnalyzerActivity`, `FileBrowserActivity`, `FileBrowserFragment`, `TabbedBrowserActivity`, or Twin Window mode.
- ID3 tag / Artist / Music Album metadata grouping for **Audio** (Albums are strictly folder-based).
- Cloud, SMB, or remote network storage aggregation.
- Built-in image editor or photo-timeline pinch-to-zoom calendar scrubber.
- Creating, renaming, or merging virtual albums independent of filesystem folders.
- Separate Main Menu tiles for Images, Videos, and Audio (using a single **Media Gallery** tile under **Organize**).

## Success Criteria
- [ ] Users can select any mounted local storage (Internal Storage, SD card, USB drive) inside **Media Gallery**, and it works both with and without indexing.
- [ ] Full **Edit Mode** (selection header with count & Select All, Tools FAB, Floating Quick Action Bar, and normal local file actions) works inside **Items**, **Albums**, and opened albums, refreshing counts and thumbnails after any mutation.
- [ ] Main Menu **Organize** section displays a single hideable/reorderable **Media Gallery** tile (also supported in custom tiles).
- [ ] Tapping **Media Gallery** opens the dedicated screen with **Images**, **Videos**, and **Audio** switcher and two tabs (category tab + **Albums**).
- [ ] The category tab groups matching media newest-first under day headers, showing thumbnail, filename, date, and file size in list view and thumbnails in grid view.
- [ ] The **Albums** tab groups matching media by containing folder, sorted `latestModified DESC` (A–Z tie-break), displaying rounded cover thumbnail, folder name, and properly pluralized localized item count.
- [ ] Tapping an album card opens a media-only view of that folder filtered to the active category, and pressing Back returns to the **Albums** tab at preserved scroll position.
- [ ] Mobile supports horizontal swipe between **Items** and **Albums** tabs; Android TV supports D-pad navigation without swipe conflicts.
- [ ] Search filters items on the category tab, albums on the **Albums** tab, and items inside an opened album.
- [ ] Header view toggle performs a direct 1-tap List ↔ Grid switch with an icon reflecting the alternate layout.
- [ ] On Android TV, all category chips, tabs, header buttons, album cards, and media items pass the Focused (yellow highlight + dark text/icons), Selected/Checked unfocused (clearly highlighted active category and tab), and Unfocused (visible frosted glass + bright white text/icons) readability standards, respecting the Colorblind Palette.
- [ ] `StorageAnalyzerActivity`, `FileBrowserActivity`, `FileBrowserFragment`, `TabbedBrowserActivity`, and Twin Window mode remain unaffected.
