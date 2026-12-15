# Specification: Recycle Bin Multi-Selection Delete & Restore Fix (Issue #83)

## Overview
Users selecting multiple files in the Recycle Bin and tapping **Delete Permanently** currently experience a bug where the confirmation dialog reports only 1 file and only 1 file is permanently deleted, leaving the remaining selected files behind. This specification defines the expected multi-selection behavior for both **Delete Permanently** and **Restore** actions in the Recycle Bin so that all selected items are accurately counted, confirmed, and processed across Mobile and Android TV.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (Recycle Bin is a dedicated screen)

## User Stories
- As a user, I want to select multiple files in the Recycle Bin and tap **Delete Permanently** so that the confirmation dialog reflects the exact number of selected files and all selected files are permanently removed upon confirmation.
- As a user, I want to select multiple files in the Recycle Bin and tap **Restore** so that all selected files are restored to their original locations reliably.
- As an Android TV user, I want to navigate, select multiple Recycle Bin items, and trigger **Delete Permanently** or **Restore** using a D-pad remote with clear focus, selection, and button readability.

## Functional Requirements
- **FR-01 (Accurate Selection Tracking):** When one or more items are selected in the Recycle Bin (via individual checkboxes, item taps in selection mode, or D-pad selection), the selection state must accurately retain all selected items until explicitly deselected, cancelled, or successfully processed.
- **FR-02 (Confirmation Dialog Count):** Tapping **Delete Permanently** with $N$ items selected must display a confirmation dialog stating the exact selected count $N$ (e.g., `"3 file(s) will be permanently deleted. This cannot be undone."`), without silently dropping or deselecting any previously selected items before or during dialog presentation.
- **FR-03 (Batch Permanent Deletion):** Confirming **Delete Forever** in the confirmation dialog must permanently delete all $N$ selected items (including their underlying trashed files and metadata) and update the Recycle Bin list, item count, and total size accordingly.
- **FR-04 (Batch Restore):** Tapping **Restore** with $N$ items selected must restore all $N$ selected items to their original locations and remove them from the Recycle Bin list, updating the item count and total size accordingly.
- **FR-05 (Post-Action Selection State):**
  - On full success, all processed items are removed from the Recycle Bin and the active selection is cleared (exiting selection action bar state if no items remain selected).
  - If the user cancels the confirmation dialog, all $N$ selected items must remain selected.
- **FR-06 (Partial Failure Handling):** If some selected items fail to delete or restore, successfully processed items are removed from the Recycle Bin, failed items remain in the list and remain selected, and a clear summary message/toast is shown indicating how many succeeded and/or failed.
- **FR-07 (Android TV D-pad Focus & Readability):** On Android TV, Recycle Bin items, checkboxes/selection indicators, bottom action buttons (**Restore**, **Delete Permanently**), and confirmation dialog buttons (**Delete Forever**, **Cancel**) must comply with the Android TV Focus & Button Readability Standard:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
  - **Selected / Checked State (Unfocused):** Selected/checked items must visibly highlight their active selection even when unfocused (using an accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette) so the user can always tell both which items are selected and where D-pad focus currently is.
  - **Unfocused State (Buttons & Controls):** Unfocused buttons and interactive controls must remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons—never static dark/black or low-contrast greyish text on a near-transparent dark background.

## Non-Functional Requirements
- **NFR-01 (Responsiveness):** Batch permanent deletion and restoration of multiple files must execute without blocking the UI thread, keeping the interface responsive.
- **NFR-02 (Data Consistency):** The displayed Recycle Bin file count and total size header must always stay synchronized with the actual remaining items after any delete or restore operation.
- **NFR-03 (Accessibility):** Selection counts, action buttons, and confirmation prompts must be clear and intelligible for screen readers and D-pad navigation.

## Edge Cases & Error States
- Selecting all items in the Recycle Bin (e.g., 3 of 3) and tapping **Delete Permanently** deletes all 3 items and transitions cleanly to the empty Recycle Bin state.
- Selecting a subset of items (e.g., 2 of 3) and tapping **Delete Permanently** or **Restore** processes only the 2 selected items and leaves the unselected item untouched and unselected.
- Rapidly toggling checkboxes or scrolling a long list of trashed items before tapping **Delete Permanently** or **Restore** must not lose or corrupt selection state.
- Cancelling the permanent-delete confirmation dialog preserves the exact $N$-item selection.
- Missing source/trashed file on disk or storage permission failure during batch delete/restore: that item is reported as failed and kept selected while valid items are processed.

## Out of Scope
- Changing the Recycle Bin retention period (e.g., 30-day auto-expiry) or storage location.
- Redesigning the Recycle Bin visual layout outside of multi-selection correctness and Android TV focus/readability compliance.
- Implementing Recycle Bin support for remote/network/cloud providers if not already supported.

## Success Criteria
- [ ] Selecting 3 files in the Recycle Bin and tapping **Delete Permanently** displays `"3 file(s) will be permanently deleted. This cannot be undone."` in the confirmation dialog.
- [ ] Confirming **Delete Forever** permanently deletes all 3 selected files, leaving 0 of those files in the Recycle Bin and updating the header count/size accurately.
- [ ] Cancelling the confirmation dialog leaves all 3 files in the Recycle Bin and still selected.
- [ ] Selecting multiple files and tapping **Restore** restores all selected files and removes them from the Recycle Bin.
- [ ] Partial failures keep only the failed items selected and show a summary error/toast.
- [ ] On Android TV, focused, selected/checked (unfocused), and unfocused states on Recycle Bin items, action buttons, and confirmation dialog buttons meet the Android TV Focus & Button Readability Standard.
