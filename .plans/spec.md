# Specification: Android TV Image Viewer Full-Screen UX & Video Thumbnail Title Reliability

## Overview
Resolve four Android TV user experience issues reported on an Onn 4K Pro:
1. Opening an image in UFM Viewer must provide a clean, truly full-screen viewing experience with no persistent top or bottom icon bars blocking or shrinking the image.
2. Users must be able to flip directly to the previous and next images in the same folder using the TV remote's Left and Right directional buttons.
3. Video thumbnail titles in TV grid views must remain consistently visible and readable across all themes, display modes, and scrolling states — never disappearing under certain videos.
4. Users must be able to zoom in and pan around images on TV without a magnifying-glass icon or control bar remaining permanently on-screen.

## Platform & Flavour Scope
- **Platforms:** Android TV (all TV boxes, sticks, and smart TVs navigated via D-pad remote). Mobile behavior remains unchanged unless needed to avoid regressions.
- **Store Flavours:** All store flavours — Google Play, Amazon, and FOSS (F-Droid). Must work 100% offline with no external service dependencies.
- **Browser Modes (if applicable):** Local & SAF storage browsers and Network/Cloud storage browsers (Standalone, Tabbed, and Twin Window where TV grid views are displayed), plus UFM Viewer.

## User Stories
- As an **Android TV user**, I want images I open in UFM Viewer to fill the entire screen with no clutter or persistent icons so that I can enjoy my photos on a big screen cleanly.
- As an **Android TV user**, I want to press **Left** and **Right** on my remote to flip directly between images in the same folder so that browsing photos feels effortless like other TV file managers.
- As an **Android TV user**, I want to summon and dismiss the viewer controls (header, zoom, rotate, edit, info, more) with a simple remote press (such as **OK / Center**), and have them stay out of the way when I am just viewing.
- As an **Android TV user**, I want to zoom in on an image and pan around it without magnifying-glass or arrow icons remaining stuck on the screen so that I can inspect photo details cleanly.
- As an **Android TV user**, I want every video thumbnail in grid view to clearly display its title with strong contrast so that I always know which video I am selecting.

## Functional Requirements

### 1. Clean Full-Screen Viewing in UFM Viewer (TV)
- **FR-01 (Full-Screen Canvas):** On Android TV, the image viewport must occupy the full screen area (edge to edge), never permanently shrunk or letterboxed vertically by reserved space for top or bottom bars.
- **FR-02 (Overlay Controls):** Top header (back, title, image metadata, info, more) and bottom control bar (pan/zoom/rotate/fit/edit controls) must float as translucent overlays on top of the full-screen image rather than reserving permanent layout space.
- **FR-03 (Clean Default / Toggleable Screen):** Users must be able to view images in a completely clean screen with all top header bars, bottom control icons, and system bars hidden.
  - Opening an image on TV shows the overlay header and controls briefly, then automatically hides them (along with system bars) after the user's configured controls auto-hide duration so the image fills the screen cleanly.
  - Pressing **OK / Center** (or **Menu**) while controls are hidden reveals the overlay controls and moves D-pad focus into the controls.
  - Pressing **Back** while controls are visible (and not inside an active edit session or unsaved changes prompt) dismisses the controls back to clean full-screen mode before a subsequent **Back** closes the viewer.
  - Controls may automatically hide after a brief period of inactivity (consistent with UFM's controls auto-hide duration setting) when the user is not actively editing.
- **FR-04 (Preserve Existing Viewer Capabilities):** Info, overflow menu (Share, Convert to PDF, Tools), rotate, fit/reset, and image edit mode (Draw, Crop, Text, Undo, Save) must all remain accessible when the overlay controls are shown.

### 2. Direct D-Pad Left/Right Image Flipping (TV)
- **FR-05 (Previous / Next Navigation):** When in clean full-screen mode and not zoomed in beyond default fit, pressing **D-pad Left** navigates directly to the previous image in the same folder and pressing **D-pad Right** navigates directly to the next image.
- **FR-06 (Smooth Sibling Bounds):** Reaching the first or last image in the folder must behave cleanly (no crash, no blank screen, no stuck focus).
- **FR-07 (No Conflict With Active Controls or Editing):** When the overlay controls are visible, **D-pad Left/Right** continues moving focus between control buttons normally. When an image edit tool (Draw, Crop, Text) is active, **D-pad Left/Right** must not accidentally switch images and lose uncommitted edits.
- **FR-08 (Reset Zoom on Image Change):** Switching to another image resets zoom and pan back to full-screen fit for the new image.

### 3. Clean-Screen Image Zoom & Pan (TV)
- **FR-09 (Zoom Mode Without Persistent Icons):** When the user presses the **Zoom** icon in the overlay controls, all controls immediately hide (clean full screen — no magnifying-glass icon remains on screen) and the viewer enters **Zoom Mode**:
  - **D-pad Up** zooms in and **D-pad Down** zooms out (multi-level, smoothly clamped).
  - **OK / Center** keeps the current zoom level and switches to **Pan Mode**.
  - Pressing **OK / Center** again in **Pan Mode** keeps the current zoom level and switches back to **Zoom Mode**.
- **FR-10 (Pan vs. Flip Coordination):**
  - In **Normal** clean mode (default fit): **D-pad Left/Right** flips directly to the previous/next image; **OK / Center** shows overlay controls.
  - In **Zoom** mode: **D-pad Up/Down** zoom in/out; **Left/Right** do not flip images.
  - In **Pan** mode: **D-pad Left/Right/Up/Down** always pan smoothly within clamped image bounds (never flipping images).
  - Pressing **Back** in **Pan** mode returns to **Zoom** mode (keeping the current zoom level).
  - Pressing **Back** in **Zoom** mode resets zoom to normal fit and returns to **Normal** clean mode, where **D-pad Left/Right** flips between images again.
- **FR-11 (Transient Zoom/Pan Mode Indicator — No Persistent Icon):** When entering **Zoom** mode or **Pan** mode on TV, show a brief, transient auto-fading hint pill explaining the current mode and button actions (e.g., *"Zoom mode — Up/Down zoom, OK pan, Back reset"* / *"Pan mode — D-pad pan, OK zoom, Back reset"*). No permanent magnifying-glass icon, zoom badge, or floating button may remain visible on screen.

### 4. Reliable Video Thumbnail Titles in TV Grid View
- **FR-12 (Always-Visible Titles):** Every video item in Android TV grid views (both **title below thumbnail** and **title overlaid on thumbnail** modes) must always render a visible, readable filename title — never blank, invisible, clipped to zero height, or hidden by recycling/scrolling state.
- **FR-13 (Contrast & Scrim Consistency):**
  - In **title below thumbnail** mode, the title text color must always contrast strongly against the TV card surface regardless of day/night resource configuration or active theme.
  - In **title overlaid on thumbnail** mode, the title text must sit over a sufficiently dark translucent bottom scrim with high-contrast bright text so bright, dark, or high-contrast video frames never obscure the title.
- **FR-14 (Consistent Focus State):** When a video tile gains or loses D-pad focus in TV grid view, the title must remain clearly readable (never blending into the focus fill or reverting to an unreadable color).
- **FR-15 (Safe Wrapping & Recycling):** Long video filenames in TV grid view must wrap or truncate cleanly without scrolling off-screen to a blank state when views are bound, scrolled, or recycled.

### 5. Android TV Focus, Selection & Unfocused Readability Standards
- **FR-16 (Focused State):** Every focusable item in the TV Image Viewer overlay (header buttons, control bar buttons, edit tools, dialogs) and TV grid view items must display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
- **FR-17 (Selected / Checked State — Unfocused):** Every selectable, checkable, or toggleable TV control (such as active edit tool toggles) must visibly highlight its active selection even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text/icons, respecting Colorblind Palette) so users can always distinguish active mode from D-pad focus.
- **FR-18 (Unfocused State — Buttons & Controls):** Every unfocused TV button and control in the overlay must remain clearly readable with a visible frosted glass surface/outline and crisp bright white text and icons — never static dark/black or low-contrast greyish text on a near-transparent dark background.

## Non-Functional Requirements
- **NFR-01 (Responsiveness):** Image flipping with Left/Right D-pad presses and overlay show/hide transitions must feel immediate and smooth on mid-range Android TV hardware (e.g., Onn 4K Pro).
- **NFR-02 (Consistency):** Clean-screen auto-hide behavior should respect the user's configured controls auto-hide preference where applicable, and stay consistent with UFM Slideshow's TV interaction model.
- **NFR-03 (Accessibility & Readability):** All overlay buttons and grid tiles must preserve content descriptions, clear focus indicators, and Colorblind Palette compatibility.
- **NFR-04 (No Regressions):** Mobile image viewer touch gestures (pinch-to-zoom, double-tap, horizontal swipe, edit tools) and mobile grid layouts must continue working without regression.
- **NFR-05 (Offline & FOSS Compliant):** No network calls, telemetry, or proprietary dependencies.
- **NFR-06 (Localization):** Any new user-facing prompts, tooltips, or toast messages (if added) must use translatable string resources with no hardcoded English strings.

## Edge Cases & Error States
- **Single image in folder:** Pressing Left/Right in clean mode does nothing harmful (no crash or blank frame).
- **Images still loading or unsupported/RAW format:** Controls can still be toggled and Left/Right still flips to neighboring images without waiting for decode to finish.
- **Large portrait or ultrawide images:** Full-screen fit scales the image to use the maximum available screen dimensions without cropping important edges by default.
- **Active edit session (Draw / Crop / Text) or unsaved edits:** Auto-hide timer must pause; pressing Back follows the existing discard/save confirmation flow rather than silently hiding controls or switching images.
- **Rotated image:** Zooming, panning, and returning to fit preserve the active rotation cleanly.
- **Rapid D-pad presses (holding Left/Right):** Flipping through many images stays responsive and keeps the header title/info synchronized with the currently shown image.
- **Videos with missing/corrupt thumbnails (placeholder icon shown):** Title beneath or over the placeholder remains clearly visible and readable.
- **Very long video filenames or filenames with special characters/delimiters:** Titles wrap or truncate cleanly within card bounds and never render blank after scrolling/recycling.
- **Switching between TV themes, day/night configurations, or Colorblind Palette:** Both viewer overlay controls and video grid titles maintain strong contrast.
- **Zoomed-in image when exiting viewer:** Pressing Back from clean zoomed-in mode returns to fit (or cleanly exits per agreed clarify decision) without leaving stuck zoom state on the next image.

## Out of Scope
- Mobile image viewer UI redesign (mobile already supports immersive touch gestures and swipe paging).
- Video playback engine changes inside UFM Player or Slideshow.
- Automatic thumbnail generation speed/codec changes (only the visibility, readability, and styling of video thumbnail titles are in scope).
- New image editing tools beyond existing Draw, Crop, Text, and Rotate features.

## Success Criteria
- [ ] Opening an image in UFM Viewer on Android TV displays the image full-screen with no persistent top header or bottom icon bar blocking or shrinking it.
- [ ] Users can toggle overlay controls on and off via remote (e.g., OK/Center to show, Back or auto-hide to dismiss), including hiding system bars in clean mode.
- [ ] Pressing **D-pad Left / Right** in clean full-screen mode flips directly to the previous/next image in the same folder without needing to focus a button.
- [ ] Zooming in and panning works on TV without leaving any magnifying-glass icon or control bar stuck on-screen.
- [ ] Video thumbnails in TV grid views (both below-thumbnail and overlay title modes) display clearly readable titles for every video, including after scrolling, recycling, focusing, and switching themes.
- [ ] All TV Image Viewer overlay controls and TV grid items comply with the Android TV 3-state standard: yellow focus fill with dark text/icons when focused, accent surface + 2dp accent border when selected/checked (unfocused), and frosted glass with visible outline + crisp white text/icons when unfocused (respecting Colorblind Palette).
- [ ] Mobile image viewer and mobile grid views suffer no regressions.
