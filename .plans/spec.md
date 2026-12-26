# Specification: Image Viewer Flash Fix & Custom Folder Icon Color Preservation

## Overview
Resolve two visual defects reported by users across Ultimate File Manager Pro:
1. Eliminate the brief visual flash that occurs for a fraction of a second before an image finishes rendering when opening the image viewer or navigating between images.
2. Preserve the user's configured global folder icon color/style (e.g., yellow) as the base folder graphic whenever a folder displays a custom icon or auto-detected app badge (such as WhatsApp or Snaptube), rather than reverting the base folder to the default light-blue color, while still respecting any explicitly chosen per-folder custom color.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** All — Standalone, Tabbed, and Twin Window (across both Local/SAF and Network/Cloud storage, in all view modes: Grid, List, and Details)

## User Stories
- As a UFM user opening an image from any storage location, I want the image viewer to transition cleanly into the image without a brief bright, blank, or mismatched visual flash so that viewing photos feels smooth and comfortable, especially in dark environments.
- As a UFM user browsing through a folder of photos, I want swiping or navigating between images to display each new image cleanly without flickering or flashing a wrong frame or background color before the image appears.
- As a UFM user who has customized the global folder icon color/style (for example, changing all folders to yellow), I want folders with manually assigned custom icons or auto-detected app badges to keep my chosen yellow folder base color so that my file browser looks visually consistent.
- As a UFM user who explicitly sets a unique color on an individual folder that also has a custom icon/badge, I want that per-folder color to take precedence over the global folder color so my per-folder customization is preserved.

## Functional Requirements

### 1. Image Viewer Flash Elimination
- **FR-01:** Opening an image from any supported storage source (local storage, SD/USB, SAF, or network/cloud shares) must present a consistent dark viewer backdrop from the moment the viewer launches until the image renders, with no brief white, light, theme-mismatched, or transitional flash before the image appears.
- **FR-02:** During initial image load, the viewer must not briefly flash a wrongly scaled, wrongly oriented, stretched, uncropped, or placeholder/previous frame before settling into the final rendered image.
- **FR-03:** Navigating or swiping between images inside the image viewer (including via touch swipe on Mobile, D-pad Left/Right on Android TV, or slideshow advancement) must transition smoothly without flashing a blank/bright screen, a stale previous image, or a momentary layout jump before the next image renders.
- **FR-04:** For slower-loading images (such as high-resolution local images or remote network/cloud images), the viewer must display a clean, non-flashing loading state over the dark viewer background until the image is ready, then reveal the image cleanly.
- **FR-05:** Image viewer behavior must remain consistent across system Light Mode, Dark Mode, and all app themes so that Light Mode system settings never cause a bright window flash when entering the dark image viewer.

### 2. Custom Folder Icon Base Color Preservation
- **FR-06:** When a folder displays a manually assigned custom icon/badge (e.g., an app icon or custom badge overlaid on the folder), the underlying base folder graphic must render using the user's active global folder icon color/style (e.g., yellow) rather than reverting to the default light-blue folder color.
- **FR-07:** When a folder displays an auto-detected app folder badge (such as known application folders like WhatsApp or Snaptube), the underlying base folder graphic must likewise render using the user's active global folder icon color/style rather than reverting to the default light-blue folder color.
- **FR-08:** Color precedence for every folder icon (with or without a custom/auto-detected badge) must follow a clear hierarchy:
  1. **Per-folder custom color** (if the user explicitly set a custom color on that specific folder), else
  2. **Global folder icon color/style** (if the user configured a global folder color or folder icon pack/style), else
  3. **Default folder color**.
- **FR-09:** Changing the global folder icon color/style in Settings must update both plain folders and badged folders (both manually assigned and auto-detected) that do not have an explicit per-folder color override, without requiring an app restart or clearing custom badges.
- **FR-10:** Removing or clearing a custom icon/badge from a folder must leave the folder displaying the expected color according to the precedence hierarchy in FR-08.
- **FR-11:** Assigning a custom icon/badge to a folder via the folder customization dialog must show an accurate preview reflecting the preserved base folder color (per-folder color if set, otherwise global folder color).
- **FR-12:** Consistent folder icon coloring with badges must apply across all browser containers (Standalone, Tabbed, and Twin Window), both Local/SAF and Network/Cloud browsers, and all layout/view modes (Grid, List, Details) on both Mobile and Android TV.

### 3. Android TV Focus & Readability Compliance
- **FR-13:** On Android TV, folder items with custom/auto-detected badges and any interactive controls in the image viewer or folder customization dialogs must continue to meet the 3-state Android TV Focus & Readability Standard:
  - **Focused state:** Standard yellow focus fill (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked state (unfocused):** Accent-tinted surface with a visible 2dp bright accent border and crisp white text/icons (respecting Colorblind Palette).
  - **Unfocused state:** Clearly readable frosted glass surface/outline with bright white text and icons — never unreadable dark/grey text on transparent dark glass.

## Non-Functional Requirements
- **NFR-01 (Perceived Performance):** Eliminating the image flash must not introduce noticeable artificial delay when opening or switching images.
- **NFR-02 (Rendering & Scrolling Performance):** Rendering global or per-folder tinted base folders combined with custom/app badges must remain smooth during fast scrolling in large directories, using appropriate caching and invalidating cached icon variants whenever the global folder color or per-folder customization changes.
- **NFR-03 (Accessibility & Theme Consistency):** Both fixes must respect all app themes, system Light/Dark mode, and Colorblind Palette settings.
- **NFR-04 (Backup & Restore Consistency):** Existing custom folder icon and color preferences must remain compatible with settings backup and restore without data loss.

## Edge Cases & Error States
- **Rapid image opening & swiping:** Rapidly opening an image, backing out, and opening a different image — or rapidly swiping through a gallery — must not flash a stale/previous image or leave a stuck loading indicator.
- **Corrupted or unreadable image:** If an image fails to decode or cannot be fetched from network/cloud storage, the viewer must show a clear error state on the dark viewer background without flashing bright colors.
- **Animated & high-res images:** Opening animated images (e.g., GIF/WebP), rotated EXIF photos, or very large images must not flash an unrotated or distorted frame before displaying correctly.
- **Full-replacement custom folder icons:** If a user assigns a standalone/full custom icon that completely replaces the folder graphic (rather than overlaying a badge on top of a folder), the replacement icon itself should not be unintentionally tinted or obscured.
- **Global color changed after custom badge assigned:** If a user first assigns a custom icon to a folder and later changes the global folder color from blue to yellow (or yellow to green), the badged folder's base color must update to the new global color (unless a per-folder color override exists).
- **Per-folder color cleared:** If a user clears a per-folder color on a badged folder, the base folder must fall back to the active global folder color (not the default blue).
- **Split/Twin Window & Tabbed refresh:** Updating a folder's custom icon or global folder color while multiple tabs or Twin Window panes are open must reflect consistently across panes/tabs.

## Out of Scope
- Redesigning the image viewer UI, editing tools, or adding new image viewer features.
- Adding new folder icon packs, new custom badge shapes, or new color picker options beyond fixing color preservation.
- Changing non-folder file type icons (e.g., PDF, audio, video, APK file icons) unless they are directly affected by the folder badge color bug.

## Success Criteria
- [ ] **No initial image flash:** Opening local or remote images on Mobile and Android TV (in both system Light Mode and Dark Mode) produces zero visible bright, blank, or mismatched flash before the image appears.
- [ ] **No navigation flash:** Swiping or D-pad navigating between images in the viewer transitions cleanly without flashing a background, blank frame, or stale image.
- [ ] **Badged folders keep global color:** Changing the global folder icon color (e.g., to yellow) keeps the yellow base folder color on both manually badged folders and auto-detected app folders (such as Snaptube and WhatsApp) across Grid, List, and Details views.
- [ ] **Per-folder color precedence:** A badged folder with an explicitly chosen per-folder custom color displays that per-folder color; clearing it falls back to the active global folder color.
- [ ] **Cross-mode & cross-platform consistency:** Both fixes work consistently across Standalone, Tabbed, and Twin Window modes, Local and Network/Cloud storage, and all store flavours on both Mobile and Android TV, while maintaining full Android TV 3-state focus/readability compliance.
