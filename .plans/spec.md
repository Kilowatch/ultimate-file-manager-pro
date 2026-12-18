# Specification: Recycle Bin Undo, Storage Analyzer Light Mode Fixes & Custom Minimum Size Units (Issue #90)

## Overview
Addresses the three user-reported items from [GitHub issue #90](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/90):
1. Provide a quick **Undo** action immediately after moving files or folders to the Recycle Bin so accidental deletions can be reversed in one tap or remote press.
2. Resolve **Light Mode** visual contrast and surface bugs in **Storage Analyzer**, including the reported storage selector rendering with a dark background and unreadable dark text, plus an audit of all Storage Analyzer screens and dialogs.
3. Update the **Custom Minimum Size** unit selector in Storage Analyzer to offer **KB, MB, GB** instead of **MB, GB, TB**.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon Appstore, FOSS / F-Droid)
- **Browser Modes (if applicable):** Standalone, Tabbed, and Twin Window (plus Storage Analyzer)

## User Stories
- As a user who just moved one or more files or folders to the Recycle Bin, I want an immediate **Undo** action so that I can restore them to their original location without leaving the current screen.
- As a Light Mode user opening Storage Analyzer, I want the storage selector and every tab, chip, card, dropdown, and dialog to render with readable text and appropriate light surfaces so that I can navigate and read information comfortably.
- As a user filtering duplicates or large files by a custom minimum size in Storage Analyzer, I want to specify sizes in **KB**, **MB**, or **GB** (instead of **TB**) so that I can target small files accurately without manual decimal conversion.
- As an Android TV user, I want all interactive controls affected by these changes (including the Undo action and Storage Analyzer dialogs/selectors) to respect standard TV focus, selection, and unfocused readability rules so that I can operate them reliably with a D-pad.

## Functional Requirements

### 1. Undo After Moving to Recycle Bin
- FR-01: Whenever one or more files or folders are successfully moved to the Recycle Bin (soft delete) from a file browser (Standalone, Tabbed, or Twin Window) or from Storage Analyzer, display a transient confirmation message (e.g., *"Moved to Recycle Bin"* / *"Moved X items to Recycle Bin"*) with an **Undo** action.
- FR-02: Activating **Undo** restores the item(s) from that delete operation back to their original location(s) and refreshes the active listing or analyzer view so the restored item(s) reappear immediately.
- FR-03: For batch deletes (multiple selected items moved to the Recycle Bin in a single operation), **Undo** restores the entire batch together.
- FR-04: The **Undo** option must NOT appear for permanent deletions (bypassing the Recycle Bin), failed deletions, or when the Recycle Bin feature is disabled.
- FR-05: After the transient banner expires or is dismissed, items remain safely in the Recycle Bin and can still be restored manually from the Recycle Bin screen.
- FR-06: If a restore fails for one or more items (e.g., missing permission, insufficient space, original parent folder removed, or a naming conflict), display a clear user-facing error or status message rather than failing silently.

### 2. Storage Analyzer Light Mode Fixes
- FR-07: Fix the Storage Analyzer storage selector bar so that in Light Mode it displays a light/theme-appropriate surface with crisp, high-contrast dark text and icons across default, pressed, and focused states — never a dark/navy background with dark unreadable text.
- FR-08: Audit and fix all Storage Analyzer screens, tabs (Overview, Large Files, Duplicates, Incomplete, Junk & related views), dropdowns/popups, detection/filter chips, cards, empty states, and dialogs so that Light Mode has consistent light surfaces, visible borders, and readable text/icon contrast throughout.
- FR-09: All Dark Mode and AMOLED Mode visuals in Storage Analyzer must remain unchanged and readable after the Light Mode fixes.

### 3. Custom Minimum Size Unit Options
- FR-10: Everywhere the **Custom Minimum Size** dialog is used in Storage Analyzer (including Duplicates and any other tab sharing this dialog), replace the **TB** unit option with **KB** so the available units are **KB**, **MB**, and **GB**.
- FR-11: Entering a numeric value with **KB**, **MB**, or **GB** applies the corresponding minimum file size filter accurately and displays the resulting filter chip label clearly using standard human-readable units.
- FR-12: Selecting **Apply** with an invalid, empty, or non-positive number prevents applying the filter and communicates the validation issue without crashing or leaving the dialog stuck.

### 4. Android TV Focus & Readability Standards
- FR-13 (**Focused State**): On Android TV, every focusable item touched by this spec (Undo action, storage selector, chips, dialogs, unit dropdown, and action buttons) must display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
- FR-14 (**Selected / Checked State — Unfocused**): Every selectable, checkable, or toggleable TV control (such as filter/detection chips and active mode selectors) must visibly highlight its active selection even when unfocused using an accent-tinted surface and bright accent border with crisp white text (respecting Colorblind Palette).
- FR-15 (**Unfocused State — Buttons & Controls**): Every unfocused TV button and interactive control must remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons — never static dark/black or low-contrast greyish text on a near-transparent dark background.

## Non-Functional Requirements
- NFR-01: Restoring items via **Undo** must not block the UI thread; show appropriate progress or completion feedback if restoring a large batch.
- NFR-02: Any new or modified English UI strings must be paired with cleanup of obsolete keys from non-English translation files so stale translations are never shown.
- NFR-03: All contrast fixes in Light Mode must satisfy clear visual legibility (target WCAG AA contrast for primary and secondary text against their surfaces).
- NFR-04: Maintain consistent behavior across Standalone, Tabbed, and Twin Window browser containers without silent failures.
- NFR-05: Changes must work identically across Google Play, Amazon Appstore, and FOSS (F-Droid) build flavours with no store-specific dependencies.

## Edge Cases & Error States
- **Partial delete in a batch:** Only the items that were actually moved to the Recycle Bin should be tracked for Undo; items that failed to move should not trigger bogus restore attempts.
- **Repeated consecutive deletes:** Moving a second item/batch while the first Undo banner is visible replaces the banner cleanly so Undo corresponds accurately to the displayed message.
- **Original location deleted or unavailable during Undo:** Report the failure clearly and keep the item safely in the Recycle Bin rather than deleting or corrupting it.
- **File name conflict on restore:** Handle safely without silently overwriting a newly created file at the original path.
- **User navigates away or closes the pane/tab before tapping Undo:** Banner dismisses gracefully without crashing or leaking context; items remain in the Recycle Bin.
- **Storage Analyzer storage selector interaction:** Pressing, focusing, or opening the dropdown in Light Mode must never flash or get stuck with dark background / dark text.
- **Decimal values with KB/MB/GB:** Decimal input (e.g., `0.5 MB` or `1.5 GB`) and integer input (e.g., `500 KB`) both calculate accurately and avoid rounding to zero.

## Out of Scope
- Undo support for permanent deletions (files deleted bypassing the Recycle Bin).
- Undo support for non-delete operations (copy, move, rename, edit).
- Full multi-level undo history stack (only the most recent Recycle Bin move shown in the active Undo banner).
- Adding **TB** back alongside **KB** (user explicitly requested removing TB and adding KB).
- Redesigning Storage Analyzer layout, information architecture, or adding new analysis tabs.

## Success Criteria
- [ ] Moving single or multiple items to the Recycle Bin displays a confirmation banner with a working **Undo** action in Standalone, Tabbed, and Twin Window file browsers and in Storage Analyzer.
- [ ] Activating **Undo** restores all items from that operation to their original locations and updates the visible list immediately.
- [ ] Permanent deletes do not display an **Undo** action.
- [ ] In Light Mode, the Storage Analyzer storage selector displays readable dark text on a light surface in default, pressed, and focused states.
- [ ] All audited Storage Analyzer tabs, chips, dropdowns, cards, empty states, and dialogs have legible contrast in Light Mode with no regressions in Dark Mode or AMOLED Mode.
- [ ] Every **Custom Minimum Size** dialog in Storage Analyzer offers **KB**, **MB**, and **GB** (with **TB** removed) and applies each unit accurately.
- [ ] On Android TV, all affected focusable, selected/checked (unfocused), and unfocused controls meet the TV Focus & Button Readability Standard (including Colorblind Palette compliance).
- [ ] Behavior is consistent across Mobile and Android TV and across Google, Amazon, and FOSS flavours.
