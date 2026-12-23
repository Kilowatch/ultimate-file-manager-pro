# Specification: Custom Per-Folder Icons

## Overview
Users want to personalize individual folders (or multiple selected folders at once) by assigning a custom image or icon selected directly through UFM's internal file browser. Users can choose from three display modes: replacing the entire folder icon with their selected image, displaying the custom icon as a badge in the bottom-right corner over the existing standard folder icon, or displaying the custom icon centered inside the standard folder body (layered card style, referencing `images/a.jpeg`). The feature is triggered through UFM's existing long-press selection → Tools / Quick Action Bar workflow on both Mobile and Android TV.

## Platform & Flavour Scope
- **Platforms:** Both Mobile (phones and tablets, portrait and landscape) and Android TV (D-pad navigation).
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid).
- **Browser Modes:** Standalone, Tabbed, and Twin Window — covering Local, SAF, Network, and Cloud storage folders.

## User Stories
- As a user organizing my folders, I want to assign a custom image or icon to a specific folder so that I can visually distinguish important folders at a glance.
- As a user customizing a folder icon, I want to choose whether the custom icon replaces the entire folder icon, appears as a bottom-right overlay badge on top of the standard folder icon, or sits centered inside the standard folder body as a layered card icon so that I can match my visual preference.
- As a user picking an icon image, I want to browse and select the image using UFM's own internal browser so that I stay inside the app and can use my familiar folder navigation.
- As a user managing many folders, I want to apply a custom icon to multiple selected folders at once so that I don't have to repeat the workflow for each folder individually.
- As a user who changes their mind, I want to reset a folder's custom icon back to the standard default icon from the same Tools workflow.
- As a user switching devices or restoring settings, I want my custom folder icons (and their stored images) preserved in Settings Backup/Restore so my customizations transfer cleanly.
- As a user customizing my interface, I want to enable or disable the "Change Folder Icon" action in Toolbar Icons settings so I can keep my Quick Action Bar tidy.

## Functional Requirements

### Entry Point & Selection Workflow
- **FR-01 — Trigger via Long-Press → Tools Menu:** Selecting one or more folders via UFM's standard long-press selection workflow exposes a **"Change Folder Icon"** action inside the **Tools** menu across Standalone, Tabbed, and Twin Window modes for Local, SAF, Network, and Cloud folders. It does not appear as a standalone Quick Action Bar button.
- **FR-02 — Folder-Only Selection Guard:** The **"Change Folder Icon"** option is shown **only** when one or more folders are selected and **zero** files are in the selection (`all selected items are folders`). If any file is selected (single file or mixed files + folders), the option is hidden.
- **FR-03 — Toolbar Icons Setting Toggle & Action Icon:** A new custom vector icon is created for the "Change Folder Icon" action (integrated with the app's existing icon customization and icon pack systems), and users can toggle the visibility of the "Change Folder Icon" option inside the Tools menu via the app's Toolbar Icons customization settings.
- **FR-04 — Consistent Behavior Across All Container Modes:** Triggering, selecting an image, applying, and resetting custom folder icons work identically whether the user is in Standalone, Tabbed, or Twin Window mode (and execute self-contained within the active pane in Twin Window mode).

### Customization Dialog & Display Modes
- **FR-05 — Display Mode Selection:** When the user invokes "Change Folder Icon," a dialog lets them choose between three display modes:
  1. **Replace Entire Icon:** The selected image replaces the folder icon completely.
  2. **Overlay at Bottom-Right:** The existing standard folder icon remains visible, with the selected custom icon rendered cleanly as a badge in the bottom-right corner.
  3. **Centered Inside Folder:** The existing standard folder icon remains visible, with the selected custom icon centered on the front face of the folder inside a subtle layered card frame (a crisp front card with a slightly offset, softer backing card peeking from behind its top-right corner, matching the style shown in `images/a.jpeg`).
- **FR-06 — Live Preview:** The dialog shows a clear preview of how the folder icon will look in the chosen display mode before applying (updating immediately when switching between Replace, Bottom-Right Overlay, and Centered Inside Folder modes or picking a new image).
- **FR-07 — Reset to Default:** When at least one selected folder already has a custom icon, the dialog includes a **Reset to Default** option to remove the custom icon and restore the standard folder icon for the selected folder(s).
- **FR-08 — Batch Apply:** When multiple folders are selected, choosing an image and display mode applies that exact icon and mode to every selected folder in one step. Choosing **Reset to Default** removes custom icons from all selected folders that have one.

### Internal Image Selection & Supported Formats
- **FR-09 — Internal Browser Picker:** Selecting the image launches UFM's internal file browser in picker mode so the user navigates to and selects an image/icon file using UFM's standard browsing experience (on both Mobile and TV).
- **FR-10 — Supported Image & Icon Formats:** The picker supports:
  - Common raster formats: **PNG, JPG/JPEG, WebP, and GIF** (static first frame).
  - Vector and icon formats: **SVG and ICO**.
- **FR-11 — Local Image Picker Source:** Users browse local device storage (including SD card / SAF-accessible local folders) to pick the custom image/icon file.
- **FR-12 — Clear Feedback on Unsupported or Corrupt Files:** If a user picks an unsupported file format, an empty file, or a corrupted/unreadable image, the app displays a clear, friendly error message and does not break the folder's existing icon.

### Persistence, Rendering & Backup
- **FR-13 — Internal Copy Storage:** When a custom icon is applied, UFM stores an internal copy of the processed image rather than relying on the original source file path. Renaming, moving, or deleting the original source image afterwards does not break the folder's custom icon.
- **FR-14 — Rendering Across Views:** Custom folder icons render consistently in both **list view** and **grid view** across Local, SAF, Network, and Cloud browsers (in Standalone, Tabbed, and Twin Window modes) and update immediately after being applied or reset.
- **FR-15 — Badge & Visual Harmony:**
  - In **Replace** mode, the image scales cleanly to fit the icon slot without distortion or harsh clipping.
  - In **Overlay** mode, the custom icon sits neatly in the bottom-right corner of the standard folder icon with readable sizing and clear separation so both the folder silhouette and the badge remain recognizable.
  - In **Centered Inside Folder** mode, the custom icon sits centered on the folder body within a subtle layered card frame (matching `images/a.jpeg`) so it remains distinct against the folder color while preserving the full folder silhouette and tab.
  - Existing selection checkmarks, focus outlines, and folder names remain legible and unobstructed in all three modes.
- **FR-16 — Cleanup on Reset:** When a folder's custom icon is reset to default (and no other folder shares the stored internal image copy), the unused internal image copy is cleaned up so storage does not grow unboundedly.
- **FR-17 — Settings Backup & Restore:** Custom folder icon mappings and their stored internal image files are included in Settings Backup export and restored on import (adjusting cleanly to the target device so icons render immediately after restore). Backups created before this feature continue to restore without error.

### Android TV Focus, Selection & Readability Compliance
- **FR-18 — Focused State (TV):** Every focusable control in the folder icon dialog, browser picker, Tools menu, Quick Action Bar, and Toolbar Icons settings MUST display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
- **FR-19 — Selected / Checked State (TV, Unfocused):** The active display mode option (**Replace Entire Icon**, **Overlay at Bottom-Right**, or **Centered Inside Folder**) MUST visibly highlight its selected state even when unfocused (`state_checked` / `state_selected` using an accent-tinted surface and 2dp bright accent border with crisp white text, respecting the active Colorblind Palette) so users can always distinguish which mode is selected versus where D-pad focus currently sits.
- **FR-20 — Unfocused State (TV Buttons & Controls):** Every unfocused button and interactive control (e.g., Cancel, Reset, Apply, Choose Image) MUST remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons — never static dark/black or low-contrast grey text on a near-transparent dark background.

## Non-Functional Requirements
- **NFR-01 — Performance & Smooth Scrolling:** Custom icons are sized appropriately for thumbnail/icon display and cached in memory so scrolling large folders in both list and grid views remains smooth without jank, lag, or excessive memory usage.
- **NFR-02 — Visual & Theme Consistency:** Dialogs, option cards, buttons, toolbars, and scrollbars follow UFM's unified visual standard on both Mobile and TV, adapting cleanly to dark and light themes as well as the active Colorblind Palette.
- **NFR-03 — Localization:** All new user-facing labels, buttons, tooltips, error messages, backup labels, and icon-picker strings are provided as translatable string resources with no hardcoded English text.
- **NFR-04 — Accessibility:** New buttons, mode cards, and preview states include clear content descriptions for screen readers and D-pad focus traversal follows a logical top-to-bottom order on TV.
- **NFR-05 — Storage Efficiency:** Stored internal image copies are appropriately downscaled/bounded for icon use rather than duplicating huge multi-megabyte originals unnecessarily.
- **NFR-06 — Safe File Handling:** Parsing SVG, ICO, and raster images handles malformed or oversized files gracefully without crashing or freezing the UI.

## Edge Cases & Error States
- **Source image deleted or moved later:** Folder continues displaying its custom icon from the internal copy with no broken placeholder.
- **Oversized image (e.g., 20 MP photo or very large SVG):** Handled safely and scaled down cleanly for icon display without out-of-memory crashes or slowdowns.
- **Animated GIF selected:** Static first frame is used cleanly without continuous animation overhead in folder lists.
- **Malformed / corrupt image, SVG, or ICO file:** Rejected gracefully with a user-friendly message; existing folder icon remains unchanged.
- **Transparent PNG / SVG / ICO:** Transparency is preserved cleanly in Replace and Bottom-Right Overlay modes; in Centered Inside Folder mode, the icon renders clearly over the front card surface.
- **Cancelling the internal browser picker:** Returns to the customization dialog without changing the folder's current icon or mode.
- **Batch apply to mixed custom/default folders:** Selected folders that already have custom icons are updated to the new icon and mode; Reset to Default clears only custom icons on the selected folders and leaves standard folders untouched.
- **Mixed file + folder selection:** "Change Folder Icon" is not applied to regular files.
- **Different storage roots & identical folder names:** Two different folders with the same name in different paths (or different network/cloud shares) store independent custom icons and never collide.
- **Network/cloud folder offline or renamed:** Existing icon mapping fails safely back to the standard folder icon without errors; no crash if the mapped path is unreachable.
- **Orientation change / window resize / Twin Window narrow pane:** Dialog and icons remain properly proportioned and legible on phones, tablets, split-screen, and TV screens.
- **Restoring backup from older app version (no folder icon data):** Completes cleanly with no errors or data loss.
- **Restoring backup onto a new device:** All exported custom folder icons reappear without broken paths.

## Out of Scope
- Changing icons of individual **files** (only folders are in scope).
- Picking custom icon images directly from **remote Network/Cloud shares** during the image-selection step (picker browses local/SAF storage).
- Automatic propagation of a parent folder's custom icon to its subfolders or contents.
- Animated GIF playback or video thumbnails as folder icons.
- Built-in online image search or downloading icon packs from the internet.
- Rewriting or modifying the existing global "App / UI Icon Customization" system (except reusing its familiar UX patterns and registering any new toolbar/action icon as required).
- Writing a custom icon file inside the target folder itself (e.g., hidden `.folder.png` files inside user folders — storage is managed internally by UFM).

## Success Criteria
- [ ] On both Mobile and Android TV, long-pressing a folder (or multiple folders, with no files selected) exposes **Change Folder Icon** in the **Tools** menu across Standalone, Tabbed, and Twin Window modes; it is hidden when only files or mixed files + folders are selected.
- [ ] The action works for Local, SAF, Network, and Cloud folders without interfering with normal file selection or other Tools actions.
- [ ] Users can toggle **Change Folder Icon** visibility in Toolbar Icons settings.
- [ ] Choosing **Replace Entire Icon** completely replaces the folder icon with the chosen image in both list and grid views.
- [ ] Choosing **Overlay at Bottom-Right** keeps the standard folder icon visible and displays the custom image clearly in the bottom-right corner in both list and grid views.
- [ ] Choosing **Centered Inside Folder** keeps the standard folder icon visible and displays the custom image centered on the folder body within a subtle layered card frame (matching `images/a.jpeg`) in both list and grid views.
- [ ] Selecting the image uses UFM's internal browser and accepts PNG, JPG/JPEG, WebP, GIF (first frame), SVG, and ICO files.
- [ ] Invalid, oversized, or corrupted files are handled gracefully with a clear error message and never crash the app or break existing icons.
- [ ] Batch applying to multiple selected folders updates all of them in a single confirmation.
- [ ] **Reset to Default** restores the standard folder icon and cleans up unused internal image copies.
- [ ] Deleting, moving, or renaming the original source image after applying does not affect the displayed custom folder icon.
- [ ] Settings Backup & Restore preserves custom folder icons and their images across devices, and older backups restore without error.
- [ ] Scrolling large folders with custom icons remains smooth on both Mobile and TV.
- [ ] On Android TV, all new/modified interactive controls pass the **Focused** (yellow highlight + dark text/icons, Colorblind Palette aware), **Selected/Checked (Unfocused)** (accent-tinted surface + 2dp accent border + white text), and **Unfocused** (frosted glass outline + bright white text/icons) readability standards.
