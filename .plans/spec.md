# Specification: Hide Image Editing Controls Outside Editing Mode (Issue #76)

## Overview
The image viewer currently displays editing-related controls—specifically the Save icon, Drawing mode, Crop mode, and Text mode—while the user is in standard image viewing mode. This specification defines the required visibility and state-transition behavior so that editing controls appear only while the user is actively in editing mode, keeping the image viewer clean and distraction-free.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV (wherever an image viewer/editor is present)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to images opened from any storage or browser mode)

## User Stories
- As a user viewing an image, I want to see only viewing-appropriate controls (such as Edit, Share, Info, Delete, or Rotate if applicable) so that the viewer UI is uncluttered and I do not accidentally trigger editing or save actions.
- As a user editing an image, I want the Save icon, Drawing mode, Crop mode, and Text mode controls to appear as soon as I enter editing mode so that I can modify and save the image.
- As a user who finishes or cancels editing, I want the editing controls to disappear again when returning to viewer mode so that the viewer returns to its clean viewing state.

## Functional Requirements
- **FR-01 (Viewer Mode Visibility):** When the image viewer opens in standard viewing mode (not actively editing), the Save icon, Drawing mode, Crop mode, and Text mode controls MUST be hidden.
- **FR-02 (Viewer Controls Retained):** In standard viewing mode, only viewer-appropriate controls (e.g., the Edit entry trigger, Share, Info, Delete, or non-destructive view/rotate actions if applicable) remain visible according to the platform's viewer layout.
- **FR-03 (Entering Editing Mode):** When the user enters editing mode (e.g., via the Edit button/action), the Save icon, Drawing mode, Crop mode, and Text mode controls MUST become visible and interactive.
- **FR-04 (Exiting / Cancelling Editing Mode):** When the user exits, saves, or cancels editing mode and returns to viewing mode, the Save icon, Drawing mode, Crop mode, and Text mode controls MUST immediately hide again, restoring viewer-only controls.
- **FR-05 (Image Navigation / Switching):** If the user navigates or swipes to another image while in viewing mode, editing controls MUST remain hidden.
- **FR-06 (Android TV Focus & Readability Standard):** On Android TV, all visible viewer and editor controls (including the Edit trigger and editing mode buttons when shown) MUST:
  - Display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text/icons when focused via D-pad.
  - Visibly highlight active selection/toggle states (e.g., active Drawing, Crop, or Text mode) even when unfocused (`state_checked="true"` / `state_selected="true"` with an accent-tinted surface, 2dp bright accent border, and crisp white text/icons, respecting Colorblind Palette).
  - Remain clearly readable in their unfocused state with a visible frosted glass surface/outline and bright primary (white) text/icons — never static dark/black or low-contrast grey text on a transparent dark background.

## Non-Functional Requirements
- **NFR-01 (Visual Consistency):** Toggling between viewer mode and editing mode MUST update control visibility cleanly without layout flicker, orphaned spacing, or overlapping UI elements.
- **NFR-02 (Accessibility & D-Pad Navigation):** Hidden editing controls MUST NOT be focusable via D-pad or screen-reader/TalkBack traversal while in viewer mode.
- **NFR-03 (State Preservation):** Configuration changes (such as screen rotation) MUST preserve the current mode (viewing vs. editing) and the corresponding control visibility.

## Edge Cases & Error States
- **Direct Launch into Edit Mode:** If any entry point launches the image screen directly into editing mode (rather than viewer mode), the editing controls (Save, Drawing, Crop, Text) SHOULD be visible immediately; otherwise they MUST start hidden.
- **Unsaved Changes on Exit:** If the user attempts to exit editing mode with unsaved changes and cancels the discard confirmation, editing mode remains active and the editing controls MUST stay visible. If they confirm discarding or complete saving, the screen returns to viewer mode (or closes as designed) and editing controls are hidden if still viewing.
- **Rapid Mode Toggling:** Repeatedly entering and exiting editing mode MUST reliably show and hide the four editing controls without leaving stale visible buttons or broken focus order.
- **Read-Only / Non-Editable Images:** If an image cannot be edited or saved (e.g., read-only source), editing controls MUST remain hidden in viewer mode (and Edit entry handled per existing viewer rules).

## Out of Scope
- Adding new image editing tools or changing how Drawing, Crop, Text, or Save algorithms work.
- Redesigning the overall image viewer layout beyond hiding/showing editing controls by mode.
- Modifying how images are opened or shared from file lists.

## Success Criteria
- [ ] Opening an image in viewer mode does not display the Save icon, Drawing mode, Crop mode, or Text mode controls.
- [ ] Entering editing mode reveals the Save icon, Drawing mode, Crop mode, and Text mode controls.
- [ ] Exiting or cancelling editing mode back to viewer mode hides the Save icon, Drawing mode, Crop mode, and Text mode controls again.
- [ ] Swiping or navigating between images in viewer mode keeps editing controls hidden.
- [ ] Hidden editing controls are unreachable by D-pad focus and TalkBack/accessibility navigation while in viewer mode.
- [ ] On Android TV, all visible viewer and editor controls satisfy Focused (yellow highlight + dark text/icons, Colorblind Palette aware), Selected/Checked (accent-tinted surface + 2dp border + white text/icons), and Unfocused (frosted glass surface/outline + bright white text/icons) readability standards.
- [ ] Screen rotation or configuration changes preserve the active mode and matching control visibility.
