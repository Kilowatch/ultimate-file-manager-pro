# Specification: Modern Android TV Selection Bar, Slide-Over Action Drawer & Header Focus Hints

## Overview
Redesign the Android TV selection (edit) mode top bar across all TV file browsers and selection-capable screens to eliminate the heavy, multi-row stacked header and unlabeled icon strips. While in selection mode, the normal header is replaced by a single sleek contextual selection bar featuring clear icon-and-text primary action pills plus a "More" button that opens a frosted-glass slide-over side drawer for all secondary actions. Outside selection mode, normal TV header icon buttons display a clear focus label when highlighted via D-pad so users immediately know what every icon does at 10-foot viewing distance.

## Platform & Flavour Scope
- **Platforms:** Android TV only (Mobile UI is unchanged)
- **Store Flavours:** All (Google Play, Amazon Appstore, FOSS / F-Droid)
- **Browser Modes:** Standalone (Local/SAF & Network/Cloud), Tabbed, and Twin Window, plus secondary TV selection screens (Recycle Bin, Empty Folder Cleaner, Twin Window App Browser)

## User Stories
- As an Android TV user managing files in edit/selection mode, I want a single, lightweight contextual top bar instead of multiple stacked rows so that I can still see my file list clearly on screen.
- As an Android TV user viewing the screen from a couch, I want every edit-mode action to display a readable text label alongside its icon so that I never have to guess what an icon does.
- As an Android TV user performing quick actions (Copy, Move, Rename, Delete), I want the most frequent actions immediately reachable on the top bar while secondary tools are neatly organized in a slide-over side drawer.
- As an Android TV user in Twin Window mode, I want the contextual selection bar to adapt cleanly to the narrower half-screen pane without clipping or awkward horizontal scrolling.
- As an Android TV user navigating the normal browser header with a D-pad, I want to see the name of the currently focused header icon (Sort, View, Create New, Search, Twin Window, Refresh, etc.) so that header tools are immediately self-explanatory.
- As an Android TV user with color vision deficiency, I want all focused and unfocused controls in the contextual bar, side drawer, and header hints to remain high-contrast and respect the active Colorblind Palette.

## Functional Requirements

### 1. Single Contextual Selection Header (Replaces Normal Header)
- **FR-01:** When selection/edit mode is entered on Android TV, the normal top header MUST be replaced in-place by a single contextual selection bar of matching height rather than stacking additional rows beneath the normal header.
- **FR-02:** When selection/edit mode is exited (via Close button, Back key, or deselecting all items), the normal top header MUST be restored smoothly and focus MUST return predictably to the file list.
- **FR-03:** The contextual selection bar MUST display on the left side:
  - A focusable **Close / Exit Selection** button (with icon and accessible label).
  - A clear **selection count indicator** (e.g., "3 selected", or "Select items…" when 0 items are selected) that updates live as items are toggled.
  - A **Select All / Deselect All** labeled pill button that reflects the current selection state.
  - When edit mode is active with **0 items selected**, only Close, the "Select items…" prompt, and Select All are displayed; primary action pills and **More** remain hidden until at least 1 item is selected.
- **FR-04:** On full-width TV file browsers (Standalone Local/SAF, Standalone Network/Cloud, Tabbed), when ≥1 item is selected, the contextual selection bar MUST display the primary actions as always-labeled **icon + text pills** on the right side (respecting user *Settings → Toolbar Icons* visibility preferences for both primary pills and the **More** drawer):
  - **Copy**
  - **Move**
  - **Rename** (strictly single-item only on TV — shown only when 1 eligible item is selected; Batch Rename is excluded on TV)
  - **Delete** (styled with danger visual emphasis)
  - **More** (opens the slide-over action drawer; hidden only if no secondary actions are applicable to the current selection)
- **FR-05:** On **Twin Window** TV panes (half-width), the contextual selection bar MUST condense gracefully so all visible pills fit without clipping or horizontal overflow: Close, compact count badge, **Copy**, **Move**, **Delete**, and **More** (with **Select All**, **Rename**, **Compare Across Panes**, and all other actions accessible inside the **More** drawer).
- **FR-06:** On secondary TV selection screens, the contextual selection bar MUST follow the same single-bar contextual pattern tailored to each screen's domain actions:
  - **Recycle Bin:** Close, count badge, Select All, **Restore**, and **Delete Permanently** (replacing any heavy stacked or mismatched selection bar).
  - **Empty Folder Cleaner:** Close, count badge, Select All, and **Delete Selected**.
  - **Twin Window App Browser:** Close, count badge, Select All, and **Extract / Copy** (plus **More** if additional actions apply).
- **FR-07:** If an inline search bar is active when entering selection mode, the contextual selection bar MUST coexist cleanly without stacking duplicate selection rows or obscuring the list.

### 2. Right-Side Slide-Over "More" Action Drawer
- **FR-08:** Selecting the **More** button on the contextual selection bar — or pressing the TV remote's **Menu** button while ≥1 item is selected — MUST open/toggle a frosted-glass slide-over action panel anchored to the right edge of the TV screen (or right edge of the active pane/screen in Twin Window).
- **FR-09:** The slide-over drawer MUST display a clear header showing the selection summary (e.g., "Actions · 3 selected") and list every applicable secondary action as a full-width focusable row containing **both its icon and its full localized text label**.
- **FR-10:** Secondary actions inside the drawer MUST achieve **full contextual feature parity with Mobile's long-press / selection tools** (replicating Mobile's exact visibility and eligibility rules so every tool that should appear for the current selection on Mobile also appears on TV, unless explicitly unsupported on TV hardware). Actions MUST be grouped into logical, clearly labeled categories (omitting any category that has no visible actions for the current selection):
  - **Selection & File Actions** (e.g., Select All, Invert/Deselect, Rename [single-item only; Batch Rename is excluded on TV], Compare in Twin Window, Open With, Share, Favorite / Unfavorite, Pin / Unpin, Tags, Copy Path, Create Shortcut, Properties / Info)
  - **Privacy & Vault** (e.g., Copy & Encrypt, Move & Encrypt, Decrypt, Hide / Unhide, Protect / Unprotect)
  - **Archive & Media Tools** (e.g., Compress, Extract Here / Extract To, Image Compress / Convert / Resize, Video/Audio Media Tools, PDF / Document Tools, Retrigger Thumbnails, Metadata / EXIF)
  - **Tools & Folder Utilities** (e.g., Checksum / Hash, Duplicate Finder, Large Files Finder, Empty Folder Cleaner, Sync / Backup actions, and any other contextual tools available in Mobile selection mode)
- **FR-11:** The drawer MUST replicate Mobile's exact dynamic eligibility rules based on the current selection context — including **per-file-type / extension / MIME-type matching** (for example: selecting a `.jpg` image surfaces image-specific tools such as Image Compress/Convert/Metadata while selecting a `.txt` file omits image/media/archive tools; selecting a `.zip`/archive surfaces Extract; selecting video/audio surfaces media tools; selecting a folder surfaces folder analysis utilities; selecting mixed types surfaces only actions valid for the combined selection), as well as storage type (Local, SAF, Network, Online Cloud), single vs. multi-selection, current item states (protected, hidden, pinned, favorited, encrypted), Twin Window mode, and user-configured toolbar/quick-action visibility preferences. Only actions valid for the exact current selection are shown.
- **FR-12:** Selecting any action inside the drawer MUST immediately dismiss the drawer and execute the chosen action identically across Standalone, Tabbed, and Twin Window environments.
- **FR-13:** Pressing the TV remote **Back** button or D-pad **Left** (from the drawer edge, when appropriate) MUST dismiss the drawer without exiting selection mode and return D-pad focus to the **More** button on the contextual selection bar.
- **FR-14:** Every existing TV selection action AND every applicable Mobile long-press / selection tool MUST be accessible (either as a primary pill on the top bar or inside the **More** drawer) — no existing TV functionality may be dropped, and TV users must no longer miss tools that Mobile users get in selection mode.

### 3. Normal TV Header Icon Focus Hints
- **FR-15:** Outside selection mode, when a user focuses any icon-only button in the normal TV top header (Back, Sort, View Mode, Create New, Search, Twin Window, Close Twin, Drive Picker, Apps Switch, Refresh, Clear All, Delete Rules, Settings, etc.), the UI MUST display a **floating frosted pill anchored just below the focused header icon** showing that button's localized text label.
- **FR-16:** The focus hint MUST update instantaneously as D-pad focus moves across header icons and MUST disappear cleanly when focus leaves the header bar (e.g., moves down into the file list) so it never clutters browsing.
- **FR-17:** The focus hint MUST never cause layout jumping or shift the file list vertically when appearing or disappearing.

### 4. Android TV Focus, Readability & Accessibility Compliance
- **FR-18:** **Focused State:** Every focusable control in the contextual selection bar, the slide-over action drawer, and the normal TV header MUST display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and dark icons when focused via D-pad.
- **FR-19:** **Unfocused State:** Every unfocused pill button, drawer row, and interactive control MUST remain clearly readable with a visible frosted-glass surface/outline and crisp bright primary (white) text and icons — never static dark/grey or low-contrast text on transparent dark glass.
- **FR-20:** Destructive primary actions (**Delete**, **Delete Permanently**) MUST retain unmistakable danger styling (red focus highlight with crisp white text/icon when focused, clearly readable frosted/tinted danger surface when unfocused).
- **FR-21:** All visible labels, category headers, and focus hints MUST use localized string resources (no hardcoded English strings).

## Non-Functional Requirements
- **NFR-01 (Vertical Space Reclaimed):** Entering selection mode on TV MUST NOT increase the top bar height compared to the normal 72dp TV header (reclaiming ~168dp of vertical space previously consumed by the 3-row stacked selection bar).
- **NFR-02 (10-Foot Legibility):** All action labels in the contextual bar, slide-over drawer, and header focus hints MUST be crisp and legible at standard Android TV 10-foot viewing distance without truncation of primary action names.
- **NFR-03 (D-Pad Ergonomics):** Reaching any primary action from the file list MUST take minimal D-pad presses (Up to the contextual bar, then Left/Right across at most 5–6 controls). Opening the **More** drawer MUST immediately move D-pad focus to the first available action row inside the drawer, and scrolling within the drawer MUST support smooth vertical D-pad navigation with visible fading scrollbars.
- **NFR-04 (Performance & Responsiveness):** Swapping between the normal header and contextual selection bar, updating selection counts, and opening/closing the slide-over drawer MUST feel instantaneous and fluid on low-end Android TV / Fire TV hardware with no dropped frames or layout thrashing.
- **NFR-05 (Cross-Container Parity):** Selection bar behavior, action availability, and drawer execution MUST work identically in Standalone, Tabbed, and Twin Window modes for both Local/SAF and Network/Cloud browsers.

## Edge Cases & Error States
- **Empty / Deselected Last Item:** Unchecking the last selected item exits selection mode automatically, closes the **More** drawer if open, restores the normal header, and keeps focus valid inside the file list.
- **Mixed-Type & Per-File-Type Selections:** Selecting a `.jpg` must show image-eligible tools that are hidden when selecting a `.txt`; selecting a `.jpg` alongside a `.txt` (mixed selection) must follow Mobile's exact rules (hiding image-only tools that cannot operate on `.txt` while keeping common actions like Copy, Move, Compress, Share, Delete).
- **Single-to-Multi Selection Transition:** If the user selects a second item while in selection mode, single-item actions (like **Rename** or **Compare**) and incompatible type-specific actions disappear cleanly from the contextual bar/drawer without breaking D-pad focus order.
- **Long Localized Action Labels:** In languages with longer words (e.g., German, Russian, Greek), primary pills on the contextual bar MUST remain readable without overlapping adjacent controls; Twin Window and narrow viewports gracefully overflow extra items into **More** if needed.
- **Back Key Layering:** Pressing Back while the **More** drawer is open closes ONLY the drawer (keeping the current selection intact). Pressing Back again exits selection mode.
- **Twin Window Independent Panes:** Entering selection mode in the left pane MUST NOT disrupt the right pane's normal header or focus, and vice versa. Opening the **More** drawer in Twin Window MUST clearly apply to the active pane's selection.
- **No Secondary Actions Available:** If the user has disabled all secondary tools in toolbar preferences or the current screen/selection has no secondary actions, the **More** button is hidden rather than opening an empty drawer.
- **Mobile Parity for Unsupported TV Actions:** Any Mobile-only action that requires hardware or OS capabilities unavailable on Android TV (if any exist) MUST be cleanly excluded rather than shown as broken or non-functional.
- **Read-Only / Restricted Storage:** Actions unavailable on read-only paths or specific network/cloud protocols MUST be hidden or omitted consistently from both the contextual bar and the **More** drawer.

## Out of Scope
- Mobile (phone/tablet) selection bars, Tools FAB, or Floating Quick Action Bar redesigns.
- Adding brand-new file operations or tools that do not already exist in the TV browsers.
- Redesigning the file list item rows, grid cards, or non-selection dialogs.
- Changing toolbar preference storage formats or adding new settings screens.

## Success Criteria
- [ ] Entering edit/selection mode on TV replaces the normal header with a single 72dp contextual selection bar (zero extra stacked rows above the file list) across Standalone Local/SAF, Standalone Network/Cloud, Tabbed, and Twin Window browsers.
- [ ] Every action in TV edit/selection mode displays both an icon and a clear localized text label (no mystery icon-only buttons).
- [ ] Primary actions (Copy, Move, Rename when 1 item, Delete, More) are immediately accessible on the contextual bar, and the right-side frosted-glass **More** drawer replicates Mobile's full long-press / selection toolset with identical dynamic visibility rules (file type, single vs. multi-select, storage type, state, Twin Window, and toolbar preferences), organized by category.
- [ ] Secondary TV selection screens (Recycle Bin, Empty Folder Cleaner, Twin Window App Browser) use the unified, lightweight contextual selection header with labeled controls.
- [ ] Focusing any icon-only button in the normal TV header displays a clean, non-jumping focus label identifying the action, and hides it when focus leaves the header.
- [ ] All focused controls in the contextual bar, slide-over drawer, and normal header show the standard yellow focus fill (respecting Colorblind Palette) with high-contrast dark text/icons (red fill with white text/icons for danger actions).
- [ ] All unfocused controls remain clearly readable with visible frosted-glass surfaces/borders and crisp bright white text/icons.
- [ ] Pressing Back closes the slide-over drawer first without losing selection, and pressing Back again exits selection mode cleanly with focus restored to the file list.
- [ ] Twin Window panes render the condensed contextual bar cleanly with no clipping, overflow, or cross-pane interference.
- [ ] Zero existing TV selection actions are lost or broken across Local/SAF, Network/Cloud, Tabbed, Twin Window, Recycle Bin, Empty Folder Cleaner, and Twin Apps.
