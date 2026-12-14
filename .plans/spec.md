# Specification: Customize Player Controls — Drag Reorder & Live Layout Preview

## Overview
Replace the space-consuming "Move Up" and "Move Down" buttons under every control item in the **Customize Player Controls** dialog with compact drag-and-drop reordering on Mobile and D-pad reorder mode on Android TV. Add a compact live visual preview bar at the top of the dialog so users can immediately see how enabled player controls will appear in order as they toggle and rearrange items.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (Media Player dialog)

## User Stories
- As a Mobile user, I want to drag player control items by a handle to reorder them instead of tapping "Move Up" / "Move Down" buttons so that the list is compact, easy to scan, and intuitive to arrange.
- As an Android TV user, I want to reorder player control items using a D-pad reorder mode (select an item to move with Up/Down and confirm to drop) so that I can rearrange controls cleanly with a remote without extra clutter.
- As a user customizing player controls, I want a live visual preview bar at the top of the dialog showing only the enabled control icons/buttons in their current order so that I can see the resulting player bar layout immediately while editing.
- As a user, I want my Portrait, Landscape (on Mobile), and TV control profiles to each show their own live preview and save their own order and visibility independently.

## Functional Requirements
- **FR-01: Remove Per-Item Move Up / Move Down Buttons**
  - Remove the separate "Move Up" and "Move Down" button rows beneath each control item in the Customize Player Controls list.
- **FR-02: Live Visual Layout Preview Bar**
  - Display a compact, pinned (non-scrolling or always-visible) live preview bar at the top of the Customize Player Controls dialog, above the scrollable control list (and below the Portrait/Landscape profile selector on Mobile).
  - The preview bar renders only the currently **Enabled** (and always-visible/protected) control icons/buttons in their exact current sequence.
  - Disabled controls do not appear in the preview bar.
  - The preview bar updates immediately in real time whenever a control is dragged/moved to a new position, toggled on/off, switched between Portrait/Landscape profiles (Mobile), or reset to default.
  - If enabled controls exceed the preview bar width, the preview bar scrolls horizontally or wraps cleanly so all enabled icons remain inspectable.
- **FR-03: Mobile Drag-and-Drop Reordering**
  - Each control row on Mobile displays a dedicated drag handle icon (e.g., on the trailing or leading edge) for touch drag-and-drop.
  - Dragging a row by its handle provides clear visual feedback (e.g., elevated/highlighted row) and smoothly reorders the list as the user drags up or down.
  - Tapping the row body (outside the drag handle) continues to toggle the control between Enabled and Disabled (except protected always-visible controls).
  - Both enabled and disabled items can be reordered freely anywhere in the list.
  - Dropping the item persists the new order immediately and notifies the active player so the live player controls reflect the change.
- **FR-04: Android TV D-Pad Reorder Mode & Visual States**
  - On Android TV, each control row displays a reorder indicator/action so the user can enter a D-pad reorder mode for that item (or use a dedicated reorder trigger on the row).
  - While an item is in reorder mode, pressing D-pad Up or D-pad Down moves the item one slot up or down in the list, updating the live preview bar immediately; pressing Select/Center/Enter (or Back) confirms/exits reorder mode and persists the new order.
  - **Focused State:** Every focusable item in the TV dialog (profile/control rows, reorder trigger, Reset to Default Layout, Close) MUST display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
  - **Selected / Checked / Reordering State (Unfocused):** Enabled/selected control rows and an active item in reorder mode MUST visibly highlight their state (accent-tinted surface + 2dp bright accent border with crisp white text/icons, respecting Colorblind Palette) so the user can always tell which controls are enabled, which item is being moved, and where D-pad focus currently is.
  - **Unfocused State:** Every unfocused TV row, button, and control MUST remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons — never static dark/black or low-contrast greyish text on a near-transparent dark background.
- **FR-05: Profile Switching & Reset to Default**
  - On Mobile, switching between Portrait and Landscape profiles immediately updates both the control list and the top live preview bar to reflect that profile's saved layout.
  - Tapping "Reset to Default Layout" restores the active profile's default order and visibility, immediately updating both the list and the live preview bar.
- **FR-06: Full Enforcement of All Control Visibility & Order in the Player**
  - Every customizable control option listed in Customize Player Controls (including Repeat, Shuffle, and all other toggleable controls) MUST be strictly respected by the live media player UI for both **visibility** (hidden when Disabled, shown when Enabled) and **display order** (rendered in the exact configured sequence) across Mobile Portrait, Mobile Landscape, and Android TV.
  - No customizable control may remain hardcoded as visible or bypass the user's saved layout configuration (other than designated protected/always-visible controls such as Quick Menu).

## Non-Functional Requirements
- **NFR-01: Responsiveness & Smooth Interaction:** Dragging on Mobile and D-pad moving on Android TV must feel immediate (no noticeable stutter when updating the list and live preview bar).
- **NFR-02: Accessibility:** Drag handles and reorder actions must have clear content descriptions / accessibility labels, and touch targets must be comfortably sized so users do not accidentally toggle visibility when grabbing the drag handle.
- **NFR-03: Localization:** Any new UI labels, hints, or accessibility descriptions must be localized cleanly without leaving stale translations in non-English string resources.

## Edge Cases & Error States
- **Protected / Always-Visible Controls:** Protected controls (such as Quick Menu) can still be reordered via drag or D-pad reorder mode, remain always visible in the live preview bar, and cannot be disabled on tap.
- **Boundary Moves:** Dragging or D-pad moving an item past the first or last position clamps safely at the list boundaries without crashing or wrapping unexpectedly.
- **Scrolling While Dragging:** Dragging an item near the top or bottom edge of the scrollable list should auto-scroll smoothly so users can move items across the full list without releasing.
- **Rapid Toggles / Reorders:** Rapidly toggling visibility or reordering multiple items in succession must persist the final consistent order and keep the live preview bar synchronized.
- **All Optional Controls Disabled:** If all toggleable controls are disabled, the live preview bar still shows any protected always-visible controls (or an appropriate empty-state hint if none are visible).
- **Dialog Dismissed Mid-Reorder:** If the dialog is closed or back-pressed while in TV reorder mode, the latest committed position is preserved cleanly without leaving the UI in a stuck state.

## Out of Scope
- Changing which player control actions exist or adding new player actions.
- Grouping/locking enabled items separately from disabled items (all items remain freely orderable in a single list).
- Editing player controls from outside the Customize Player Controls dialog.

## Success Criteria
- [ ] "Move Up" and "Move Down" buttons are completely removed from every control row in Customize Player Controls.
- [ ] A live visual preview bar is visible at the top of the dialog showing only enabled controls in their current order, updating immediately on reorder, toggle, profile switch, and reset.
- [ ] Mobile users can smoothly drag-and-drop any control row (enabled or disabled) by its drag handle, while tapping the row still toggles visibility (for non-protected items).
- [ ] Android TV users can reorder any control row using D-pad reorder mode (Up/Down to move, Select/Enter to confirm), with full compliance for Focused (yellow highlight + dark text/icons), Selected/Checked/Reordering (accent surface + 2dp border + white text), and Unfocused (frosted glass + bright white text/icons) states, respecting Colorblind Palette.
- [ ] All layout changes persist across dialog reopens and immediately update the media player controls.
- [ ] Disabling, enabling, or reordering any individual control option (including Repeat and every other listed control) reliably hides, shows, and reorders that control in the actual media player across Mobile Portrait, Mobile Landscape, and Android TV.
