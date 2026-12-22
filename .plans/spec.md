# Specification: One-Time Permanent Delete Toggle in Recycle Bin Confirmation Dialog

## Overview
When the Recycle Bin option is active, deleting a file or folder displays a **"Move to Bin"** confirmation dialog that only allows moving the item(s) to the Recycle Bin. Users who want to bypass the Recycle Bin for a specific deletion currently have to change their Recycle Bin setting, configure a per-folder delete rule, or manually empty the Recycle Bin afterward. This specification adds an optional **"Delete permanently"** checkbox/toggle directly inside Recycle Bin confirmation dialogs so users can perform a one-time permanent deletion without changing their saved preferences.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** All (Standalone, Tabbed, and Twin Window), plus in-app Media Viewer and Slideshow delete confirmation dialogs

## User Stories
- As a Mobile user with Recycle Bin enabled, I want to check a **"Delete permanently"** toggle in the **"Move to Bin"** dialog so that I can permanently delete specific large or unwanted files immediately without visiting Settings or emptying the Recycle Bin later.
- As an Android TV user navigating with a D-pad remote, I want to focus and toggle the **"Delete permanently"** option inside the confirmation dialog with clear focus and readability states so that I can safely choose between moving to Recycle Bin and permanent deletion from the couch.
- As a user who deletes items across different contexts (File Browser, Tabbed mode, Twin Window mode, Media Viewer, and Slideshow), I want the same consistent toggle behavior in every **"Move to Bin"** confirmation dialog.
- As a safety-conscious user, I want the toggle to always start unchecked so that I never accidentally bypass the Recycle Bin due to a previous deletion.

## Functional Requirements
- **FR-01:** Whenever a delete confirmation dialog is shown in **Move to Bin** mode (because the Recycle Bin is enabled and applies to the targeted item(s)), the dialog MUST display a **"Delete permanently"** checkbox/toggle control.
- **FR-02:** The **"Delete permanently"** toggle MUST default to **unchecked (OFF)** every time the confirmation dialog opens. Its state MUST NOT be persisted across dialogs, screens, or app sessions.
- **FR-03:** When the toggle is **checked (ON)**, the dialog MUST dynamically update in place to reflect permanent deletion:
  - Title switches to permanent deletion wording.
  - Message switches to a warning stating that the selected item(s) will be permanently deleted and cannot be recovered (preserving the selected item count / context).
  - Primary confirm button label switches to permanent deletion wording (e.g., **"Delete Permanently"** / **"Delete"**).
- **FR-04:** When the toggle is **unchecked (OFF)** again, the dialog MUST dynamically revert its title, message, and primary confirm button back to the original **"Move to Bin"** wording.
- **FR-05:** Confirming the dialog while the toggle is **checked (ON)** MUST bypass the Recycle Bin and permanently delete the selected item(s).
- **FR-06:** Confirming the dialog while the toggle is **unchecked (OFF)** MUST preserve existing behavior and move the selected item(s) to the Recycle Bin.
- **FR-07:** Toggling **"Delete permanently"** for a single confirmation MUST NOT modify the user's global Recycle Bin setting or any per-folder delete rules.
- **FR-08:** The toggle MUST be available consistently across every Recycle Bin confirmation dialog:
  - Standalone File Browser
  - Tabbed File Browser
  - Twin Window File Browser
  - Media Viewer
  - Slideshow Viewer
- **FR-09:** When a delete confirmation dialog is already in **permanent delete** mode (for example, when Recycle Bin is globally disabled, overridden by a permanent-delete folder rule, or not applicable to the item being deleted), the toggle MUST be hidden.
- **FR-10:** On successful permanent deletion via the toggle, the post-delete feedback MUST reflect permanent deletion and MUST NOT offer a Recycle Bin "Undo" / restore action for those items.
- **FR-11:** All new user-facing labels and warning text for the toggle and dynamic dialog states MUST use localized string resources (no hardcoded English text).
- **FR-12:** On **Android TV**, the toggle control and all dialog buttons MUST comply with the TV focus and readability standards:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** When the toggle is checked and not currently focused, it MUST remain visibly distinguishable using an accent-tinted surface and 2dp bright accent border with crisp white text/icon (respecting the active Colorblind Palette).
  - **Unfocused State:** Unfocused buttons and the unchecked toggle MUST remain clearly readable with a visible frosted glass surface/outline and bright white text/icons — never dark/low-contrast text on transparent dark glass.

## Non-Functional Requirements
- **NFR-01:** Toggling between **Move to Bin** and **Delete permanently** MUST feel instantaneous with no noticeable layout flicker or jump; the Cancel button and confirm action must remain cleanly accessible without clipping on small screens or large font scales.
- **NFR-02:** Accessibility: the toggle must expose a clear label, checked/unchecked state, and adequate touch target size on Mobile; on Android TV, D-pad Up/Down navigation between the toggle, confirm button, and Cancel button must be intuitive and never trap focus.
- **NFR-03:** Safety: the default unchecked state and explicit permanent-delete warning text must clearly prevent accidental data loss.
- **NFR-04:** Visual consistency: on both Mobile and Android TV, the dialog must match the existing glass dialog aesthetic and visual hierarchy.

## Edge Cases & Error States
- **Mixed or multiple-item selection:** When multiple files and/or folders are selected and the dialog is in **Move to Bin** mode, toggling **"Delete permanently"** applies to all items in that confirmation and accurately updates the count in the message.
- **Empty or mixed per-folder delete rules:** If the user selects items where a per-folder rule forces permanent deletion for all items, the toggle is hidden. If the dialog presents **Move to Bin** mode (applicable to Recycle Bin), toggling **Delete permanently** overrides the move-to-bin behavior for that confirmation only.
- **Dialog dismissed/cancelled:** Tapping **Cancel**, tapping outside the dialog, or pressing Back discards the toggle state and deletes nothing.
- **Repeated deletions in sequence:** Checking **"Delete permanently"** on one deletion, completing it, and then immediately deleting another item MUST show the dialog again with the toggle reset to **unchecked (OFF)**.
- **Permanent deletion failure:** If one or more items cannot be permanently deleted (e.g., permission denied, read-only storage, file no longer exists), existing error handling and failure feedback apply without moving failed items to the Recycle Bin or crashing.
- **Large font scale / small screens:** Dynamic message length when warning about permanent deletion must remain readable and not push action buttons off-screen.
- **Configuration changes (screen rotation):** If the dialog remains visible across UI changes or is recreated, it must not silently turn ON permanent deletion without user action.

## Out of Scope
- Changing the default global Recycle Bin setting from the confirmation dialog.
- Remembering or persisting the **"Delete permanently"** toggle state between deletions.
- Adding a permanent-delete shortcut button directly to the bottom quick action bar or toolbar.
- Changing per-folder delete rules behavior or settings.
- Emptying the Recycle Bin itself or deleting items already inside the Recycle Bin (those are already permanent).
- Network/cloud/remote storage deletions that do not use the local Recycle Bin.

## Success Criteria
- [ ] In Standalone, Tabbed, Twin Window, Media Viewer, and Slideshow Recycle Bin confirmation dialogs, a **"Delete permanently"** toggle is visible whenever the dialog is in **Move to Bin** mode.
- [ ] The toggle is **unchecked (OFF)** every time the dialog opens, including immediately after a previous deletion where it was checked.
- [ ] Checking the toggle immediately updates the dialog title, warning message, and confirm button to permanent deletion wording; unchecking it reverts all three back to **Move to Bin** wording.
- [ ] Confirming with the toggle checked permanently deletes the item(s) without placing them in the Recycle Bin and without showing a Recycle Bin restore/undo option.
- [ ] Confirming with the toggle unchecked moves the item(s) to the Recycle Bin as before.
- [ ] Global Recycle Bin preference and per-folder delete rules remain unchanged after using the toggle.
- [ ] The toggle is hidden whenever the confirmation dialog is already in permanent delete mode.
- [ ] On Android TV, Focused (yellow fill + dark text/icons), Selected/Checked unfocused (accent tint + 2dp accent border + crisp white text), and Unfocused (frosted glass + visible border + crisp white text) states all meet readability standards and respect the Colorblind Palette.
- [ ] All new strings are localized resources with no hardcoded English text.
