# Specification: Image Viewer, Image Editor & File Actions Improvements

## Overview
This specification defines a cohesive set of bug fixes and enhancements for Ultimate File Manager Pro's image viewer (**UFM Viewer**), image editor, and file action menus. It resolves gesture drift at default zoom and silent HEIC-to-JPG conversion, redesigns UFM Viewer's button layout to adopt **UFM Slideshow**'s clean button styling, introduces double-tap zoom, an image EXIF metadata viewer, a unified three-dot (⋮) overflow menu with a full **Tools** option, a safe edit-save prompt, and a full-featured text annotation tool in the image editor.

## Platform & Flavour Scope
- **Platforms:** Both Mobile (Phone/Tablet) and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A for Viewer/Editor screens; consistent action parity with Standalone, Tabbed, and Twin Window file-action/Tools flows where the three-dot (⋮) overflow menu and Tools sheet are exposed
- **Storage Sources:** Local storage and SAF (SD card / USB) for full viewing, metadata, and editing/saving; remote/network/cloud files remain read-only or save-as-local-copy only

## User Stories
- As a user browsing photos in UFM Viewer, I want the image to stay locked at default zoom when I swipe horizontally so that I can flip between photos smoothly without the image drifting around.
- As a user inspecting photo details, I want to double-tap to zoom smoothly into a specific area and double-tap again to return to fit-to-screen so that inspecting details feels fast and natural.
- As a user viewing or browsing images, I want a redesigned UFM Viewer button bar inspired by UFM Slideshow and a three-dot (⋮) overflow menu (including a **Tools** entry with all file tools) so that all actions reachable by long-press are also clearly discoverable with a single tap or D-pad press.
- As a photographer or power user, I want an **Info** option in the viewer to inspect file details and EXIF metadata (camera, exposure, ISO, focal length, GPS, dates, dimensions) without clutter from missing fields.
- As a user editing an image, I want a clear save prompt asking whether to **Save as copy** or **Replace original** (with a destructive confirmation step) so I never accidentally overwrite my original photo.
- As a user editing a HEIC photo, I want the app to preserve HEIC format when possible or explicitly warn me before saving as a JPG copy (with Replace Original disabled) so my original HEIC is never silently replaced or converted without consent.
- As a user annotating images in the editor, I want a **Text** tool to add, position, resize, rotate, style, edit, and delete text overlays that bake accurately into the saved image at full resolution.

## Functional Requirements

### Bug Fix 1 — Lock Pan/Drift at Default Zoom & Clean Paging Handoff
- **FR-01:** At default (fit-to-screen / unzoomed) scale, the displayed image MUST remain locked in place; vertical, diagonal, or horizontal touch drags MUST NOT cause the image to drift or pan freely.
- **FR-02:** At default scale, horizontal swipes MUST navigate cleanly to the previous or next image in the current folder/list.
- **FR-03:** Panning MUST only be enabled when the image is zoomed in above default fit scale, and MUST be strictly clamped to the image's edges so the user cannot pan beyond the image bounds.
- **FR-04:** Pan/zoom gestures MUST NOT conflict with horizontal paging swipes; when zoomed in and panned to a horizontal edge, continuing to swipe in that direction hands off cleanly to paging to the adjacent image.

### Feature 1 — Double-Tap to Zoom
- **FR-05:** Double-tapping an image at default fit scale MUST smoothly animate a zoom-in centered on the tapped point.
- **FR-06:** Double-tapping an image while zoomed in MUST smoothly animate back to the default fit-to-screen view.
- **FR-07:** Double-tap zoom state MUST stay fully consistent with pinch-to-zoom (and TV zoom controls), respecting sensible minimum (fit-to-screen; never zoom below fit) and maximum zoom bounds (no endless zoom).

### Feature 5 — UFM Viewer Layout Redesign, Three-Dot (⋮) Overflow Menu & "Tools" Entry
- **FR-08:** Redesign the **UFM Viewer** action/overlay layout to adapt the button-bar layout style of **UFM Slideshow**, showing only the controls appropriate to UFM Viewer (do NOT copy over all Slideshow-specific buttons).
- **FR-09:** Add a **three-dot (⋮) overflow menu** in UFM Viewer (and in gallery/media grid items where it fits the existing UI) providing access to the same file actions currently reachable via long-press (such as Share, Delete, Rename, Details/Info, Edit, etc.).
- **FR-10:** Include a **"Tools"** item inside the three-dot (⋮) overflow menu. Selecting **Tools** MUST present the complete set of file tool options equivalent to opening Tools when **"Floating Quick Action Bar"** is disabled in Long Press Toolbar Icons.
- **FR-11:** Existing long-press interactions MUST continue working unchanged; the three-dot (⋮) menu is an additional entry point, not a replacement.
- **FR-12:** Both long-press actions and the three-dot (⋮) overflow menu MUST share the same underlying action handling so behavior stays identical and unduplicated.

### Feature 2 — Image Info / Metadata View
- **FR-13:** Provide an **Info** option in UFM Viewer (accessible via the viewer action bar and/or three-dot overflow menu) that opens a bottom sheet or dialog displaying image metadata.
- **FR-14:** Display the following fields when available:
  - File name
  - Full file path (or human-readable storage location for SAF/remote items)
  - Resolution (`width × height`, accounting for orientation metadata)
  - File size (formatted in human-readable units)
  - Date taken
  - Date modified
  - Key EXIF metadata: camera make & model, aperture, shutter speed, ISO, focal length, and GPS coordinates (when present).
- **FR-15:** Any field or EXIF tag that is missing, empty, or unavailable MUST be omitted/hidden cleanly — never show blank labels, `"null"`, `"0/0"`, or crash.

### Feature 4 — Save Prompt for Edited Images
- **FR-16:** Saving an edit in the image editor MUST present a save prompt dialog with three choices: **"Save as copy"**, **"Replace original"**, and **"Cancel"**.
- **FR-17:** Selecting **"Save as copy"** MUST create a new file with a non-conflicting name alongside the original (or in a writable local destination when editing a remote/read-only source) and leave the original untouched.
- **FR-18:** Selecting **"Replace original"** MUST require an explicit confirmation step warning the user that overwriting the original file is destructive before modifying the file.
- **FR-19:** Saving MUST preserve existing metadata (EXIF data, orientation, date taken) where possible.
- **FR-20:** Saving MUST properly handle Local storage and SAF (SD card / USB) permissions and scoped storage. For remote/network/cloud sources, overwriting the remote original is out of scope — saving MUST only allow saving as a local copy (with clear messaging).
- **FR-21:** If saving fails (e.g., permission denied, read-only volume, low storage, I/O error), display a clear, actionable error message and preserve the user's in-progress edits so work is not lost.

### Bug Fix 2 — HEIC Edit Format Preservation & JPG Fallback Warning
- **FR-22:** Editing a HEIC/HEIF image MUST NOT silently convert to JPG or automatically write a new file without user choice; saving MUST go through the Save Prompt (FR-16).
- **FR-23:** When the platform/device supports HEIC encoding, edited HEIC images MUST be saved in HEIC format by default, supporting both "Save as copy" and "Replace original" (with confirmation).
- **FR-24:** When the platform/device does **not** support HEIC encoding, the app MUST warn the user **before** saving that the output will be saved as JPG, disable **"Replace original"** (to prevent unexpected file-extension changes or accidental loss of the original HEIC), and let the user choose **"Save as JPG copy"** or **"Cancel"**.

### Feature 3 — Text Annotation in the Image Editor
- **FR-25:** Add a **Text** tool to the image editor allowing users to add one or more text annotations onto the image.
- **FR-26:** Users MUST be able to drag a placed text item to reposition it, and resize and rotate it (via pinch/two-finger gestures and/or on-screen controls).
- **FR-27:** Provide customization options for text annotations: text color, font size, and font styles (at minimum bold, italic, and a curated list of font styles).
- **FR-28:** Users MUST be able to select an already-placed text item to edit its content/styling or delete it prior to saving.
- **FR-29:** On save, all placed text annotations MUST be baked into the exported image at the exact visual position, scale, and rotation relative to the full-resolution image, independent of display resolution, aspect ratio, or EXIF orientation.

### Delivery Sequence
- **FR-30:** Implementation and verification SHOULD proceed in the following order: Bug 1 → Feature 1 → Feature 5 → Feature 2 → Feature 4 → Bug 2 → Feature 3.

## Non-Functional Requirements
- **NFR-01 (Performance & Memory):** Handling very large high-resolution images in the viewer, metadata reader, and editor (including baking text annotations) MUST avoid out-of-memory crashes and maintain smooth gesture/animation frame rates.
- **NFR-02 (No Unnecessary Dependencies):** Avoid introducing new third-party dependencies unless strictly required and explicitly justified.
- **NFR-03 (Android TV Focus — Focused State):** Every focusable element on Android TV across UFM Viewer buttons, the three-dot (⋮) overflow menu, the Tools menu/sheet, the Image Info dialog, the Save Prompt and confirmation dialogs, and Image Editor controls MUST display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
- **NFR-04 (Android TV Focus — Selected / Checked State When Unfocused):** Every selectable, checkable, or toggleable TV button, chip, font style, color swatch, or tool control MUST visibly highlight its active selection even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette) so the user can always distinguish both the active selection and current D-pad focus.
- **NFR-05 (Android TV Focus — Unfocused Readability):** Every unfocused TV button and interactive control MUST remain clearly readable with a visible frosted glass surface/outline and crisp bright white text and icons — never dark/grey low-contrast text on a near-transparent dark background.
- **NFR-06 (Accessibility & Localization):** All new visible labels, buttons, dialogs, and warnings MUST use localized string resources and appropriate content descriptions.
- **NFR-07 (Testability):** Gesture/zoom/pan clamping logic and edit save/HEIC-fallback/naming logic MUST be covered by automated tests where practical, alongside a manual verification checklist per item.

## Edge Cases & Error States
- **Very large images:** High-megapixel photos (e.g., 50MP+ / 100MP+) must not OOM during viewing, zooming, or baking text annotations on save.
- **Images with no EXIF or corrupt EXIF:** Info view shows available file system metadata (name, path, dimensions, size, modified date) and silently omits missing EXIF entries without crashing.
- **Orientation / rotation metadata:** Portrait/rotated images with EXIF orientation tags must display accurate dimensions in Info, zoom/pan within the visually oriented bounds, and bake text annotations in the exact visual position after save.
- **Read-only files / read-only storage:** "Replace original" fails gracefully or is prevented with a clear explanation; user can still choose "Save as copy" to a writable location.
- **Low storage / disk full:** Failed writes clean up any partial temporary output files so neither the original nor the directory is left corrupted, and display a clear error message.
- **SAF (SD card / USB) permissions:** Missing or revoked SAF write permissions prompt or report a clear error rather than silently failing.
- **Remote / network / cloud images:** Opening Info displays available metadata; editing restricts saving to a local copy rather than attempting an unsupported remote overwrite.
- **Filename collisions on "Save as copy":** Repeatedly saving copies generates unique non-conflicting names (e.g., incrementing suffix) without overwriting prior copies.
- **Empty or whitespace-only text annotation:** Dismissing or confirming empty text does not leave an invisible stray annotation box on the canvas.
- **Multiple text annotations & overlapping gestures:** Selecting, dragging, resizing, or deleting one text item works cleanly without accidentally corrupting others or losing edits when cancelling save.
- **HEIC on devices without HEIC encoder:** Explicit pre-save warning explains JPG fallback; "Replace original" is disabled so the original `.heic` cannot be silently lost.

## Out of Scope
- Uploading edited images back to remote network/cloud servers (SMB, FTP, SFTP, WebDAV, Cloud drives).
- Adding all UFM Slideshow-specific playback/slideshow buttons to UFM Viewer.
- Replacing or removing existing long-press file actions.
- Advanced vector/layer project files (text annotations are flattened/baked into the raster image upon save).
- Refactoring unrelated screens or non-image file viewers.

## Success Criteria
- [ ] At default zoom, swiping horizontally navigates smoothly between images with zero unintended vertical/diagonal pan or drift.
- [ ] Panning is restricted to zoomed-in states, clamped strictly to image edges, and hands off cleanly to paging when swiping past a horizontal edge.
- [ ] Double-tapping smoothly zooms in around the tap point and double-tapping again smoothly returns to default fit, staying consistent with pinch-to-zoom and sensible min/max limits.
- [ ] UFM Viewer adopts UFM Slideshow's button-bar layout style (with only viewer-appropriate buttons) and includes a three-dot (⋮) overflow menu with all long-press actions plus a **Tools** entry matching the full Tools option set (when Floating Quick Action Bar is disabled).
- [ ] Long-press menus continue to work identically and share underlying action handling with the three-dot (⋮) menu.
- [ ] Image Info view displays all available file and EXIF metadata accurately and cleanly hides any missing fields without crashes.
- [ ] Saving an edited image always opens the Save Prompt ("Save as copy", "Replace original" with confirmation, "Cancel"), preserves EXIF/metadata where possible, handles Local & SAF storage cleanly, and shows clear errors on failure.
- [ ] Editing a HEIC image never silently creates a JPG; it preserves HEIC when supported, or warns the user before saving and restricts options to "Save as JPG copy" / "Cancel" (disabling "Replace original") when HEIC encoding is unsupported.
- [ ] The Image Editor Text tool supports adding, dragging, resizing, rotating, styling (color, size, bold/italic/font styles), editing, and deleting text items, and bakes them at the exact position, scale, and rotation on full-resolution export.
- [ ] All Android TV UI additions and updated controls pass Focused (yellow highlight / Colorblind Palette + dark text/icons), Selected/Checked unfocused (accent tint + 2dp border + crisp white text), and Unfocused (frosted glass + bright white text/icons) readability verification.
- [ ] Automated unit tests cover core gesture clamping and save/naming/HEIC-fallback logic, and a manual test checklist is provided for all 7 items.
