# Implementation Plan: One-Time Permanent Delete Toggle in Recycle Bin Confirmation Dialog

## Goals
Implement [spec.md](file:///F:/Share/UFM/.plans/spec.md) by adding a one-time **"Delete permanently"** checkbox/toggle to every Recycle Bin (**"Move to Bin"**) confirmation dialog on both Mobile and Android TV (all store flavours: Google Play, Amazon, FOSS):
- Visible whenever a dialog is in **Move to Bin** mode (`isAllRecycleBin` / `recycleEnabled == true`).
- Always unchecked (OFF) on open, never persisted.
- Dynamically updates title, warning message (with item count/name), and primary confirm button between **Move to Bin** and **Delete permanently** wording.
- Bypasses the Recycle Bin and skips undo/restore feedback when checked, without changing global Recycle Bin settings or per-folder delete rules.
- Full Android TV D-pad focus, selected/checked unfocused, and unfocused readability compliance using existing theme-aware selectors (`@drawable/selector_tv_button`, `@color/tv_button_text_selector`).

## Architecture Overview
Instead of introducing a new dialog layout or duplicating state-toggle logic across browsers, we reuse the existing shared glass confirmation layouts (`dialog_file_delete_confirm.xml` and `dialog_file_delete_confirm_tv.xml`) and add a **hidden-by-default** (`android:visibility="gone"`) toggle row (`@+id/rowDeletePermanent`).

Because `TvRemoteActivity`, `FolderDeleteRulesActivity`, `RecycleBinActivity`, and `DevicePairingActivity` also inflate `dialog_file_delete_confirm(_tv)` for non-Recycle-Bin confirmations, defaulting `rowDeletePermanent` to `gone` guarantees zero unintended UI changes in those dialogs.

A single helper method in `DeleteFlowDialogHelper.kt` (`bindPermanentDeleteToggle` + `buildPermanentDeleteMessage`) will manage the toggle visibility, initial reset, dynamic text updates, and TV `isSelected` state so `DeleteFlowDialogHelper`, `SlideShowActivity`, and `ViewerFileActionsHelper` share identical behavior with zero drift.

```mermaid
flowchart TD
    A[User taps Delete] --> B{Effective mode?}
    B -- "Permanent / Mixed" --> C[rowDeletePermanent = GONE]
    B -- "Move to Bin (Recycle Bin active)" --> D[rowDeletePermanent = VISIBLE, unchecked]
    D --> E{User toggles checkbox/row}
    E -- "ON (forcePermanent = true)" --> F["Title: Delete permanently?<br/>Message: Permanent delete warning<br/>Button: Delete Forever<br/>TV row: isSelected = true"]
    E -- "OFF (forcePermanent = false)" --> G["Title: Move to Bin<br/>Message: Move N file(s) to Recycle Bin?<br/>Button: Move to Bin<br/>TV row: isSelected = false"]
    F --> H["onConfirm(forcePermanent = true)<br/>Permanent delete, no Undo snackbar"]
    G --> I["onConfirm(forcePermanent = false)<br/>Move to Recycle Bin, Undo snackbar"]
```

## Files to Create
None — all changes extend existing layouts, helper, and callers.

## Files to Modify

### 1. Strings
#### `app/src/main/res/values/strings.xml`
- **What:** Add one new string resource (no existing strings modified, so no translation deletions required):
  ```xml
  <string name="delete_permanently_checkbox">Delete permanently</string>
  ```
- **Reused existing strings:**
  - `R.string.move_to_bin` (`"Move to Bin"`)
  - `R.string.recycle_bin_move_confirm` (`"Move %d file(s) to Recycle Bin?"`)
  - `R.string.delete_title` (`"Delete permanently?"`)
  - `R.string.delete_confirm` (`"Delete Forever"`)
  - `R.string.delete_message_single_folder`, `R.string.delete_message_single_item`, `R.string.delete_message_mixed`, `R.string.delete_message_folders`, `R.string.delete_message_files`

---

### 2. Dialog Layouts (Mobile & Android TV)
> Verified via workspace search: no overrides exist in `app/src/foss/res/` or `app/src/tv/res/` for `dialog_file_delete_confirm*.xml`.

#### `app/src/main/res/layout/dialog_file_delete_confirm.xml` (Mobile)
- **What:** Insert a hidden-by-default toggle row between `txtDeleteMessage` (line 56) and `btnDeleteConfirm` (line 60).
- **Key details:**
  - Reduce `txtDeleteMessage`'s `layout_marginBottom` from `24dp` to `16dp`.
  - Add `@+id/rowDeletePermanent` (`LinearLayout`, horizontal, `minHeight="48dp"`, `gravity="center"`, `paddingHorizontal="12dp"`, `background="?attr/selectableItemBackground"`, `visibility="gone"`, `layout_marginBottom="16dp"`).
  - Inside: `MaterialCheckBox` (`@+id/cbDeletePermanent`, `android:text="@string/delete_permanently_checkbox"`, `android:textColor="@color/mobile_text_primary"`, `android:textSize="14sp"`, `app:buttonTint="?attr/ufmDenied"`, `android:checked="false"`, `android:minHeight="48dp"`).
  - Clicking `rowDeletePermanent` toggles `cbDeletePermanent.isChecked` so the entire row is a comfortable 48dp touch target.

#### `app/src/main/res/layout/dialog_file_delete_confirm_tv.xml` (Android TV)
- **What:** Insert a hidden-by-default focusable toggle row between `txtDeleteMessage` (line 49) and the buttons `LinearLayout` (line 52).
- **Key details:**
  - Reduce `txtDeleteMessage`'s `layout_marginBottom` from `26dp` to `16dp`.
  - Add `@+id/rowDeletePermanent` (`LinearLayout`, horizontal, `width="wrap_content"`, `minHeight="48dp"`, `gravity="center_vertical"`, `paddingHorizontal="20dp"`, `background="@drawable/selector_tv_button"`, `focusable="true"`, `clickable="true"`, `visibility="gone"`, `layout_marginBottom="20dp"`).
  - Inside:
    - `CheckBox` (`@+id/cbDeletePermanent`, `focusable="false"`, `clickable="false"`, `duplicateParentState="true"`, `app:buttonTint="@color/tv_button_text_selector"`, `importantForAccessibility="no"` — outer row exposes state).
    - `TextView` (`@+id/txtDeletePermanentLabel`, `text="@string/delete_permanently_checkbox"`, `textColor="@color/tv_button_text_selector"`, `textSize="15sp"`, `fontFamily="sans-serif-bold"`, `duplicateParentState="true"`, `layout_marginStart="8dp"`).
  - **TV Focus & Readability Compliance:**
    - **Focused:** `@drawable/selector_tv_button` fills `?attr/ufmFocusFill` with glow + `?attr/ufmFocusMarkerBar`, and `@color/tv_button_text_selector` turns both checkbox tint and label to `?attr/ufmFocusFillText` (dark text).
    - **Selected/Checked (Unfocused):** Setting `rowDeletePermanent.isSelected = true` activates `@drawable/selector_tv_button`'s `state_selected="true"` (`?attr/ufmFocusAccentSurface` + `2dp` `?attr/ufmFocusAccent` border) while label/checkbox remain crisp `@color/tv_text_primary` (white).
    - **Unfocused (Unchecked):** `@color/tv_glass_white_10` + `1dp` `@color/tv_glass_border_strong` outline with crisp `@color/tv_text_primary` (white) text/checkbox.

---

### 3. Shared Dialog & Execution Helper
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/DeleteFlowDialogHelper.kt`
- **What:**
  1. Extract `buildPermanentDeleteMessage(context, totalCount, folderCount, fileCount, singleItemName): String` to reuse lines 90–101 in both permanent mode and toggled-permanent mode.
  2. Add `bindPermanentDeleteToggle(dialogView, isTv, onToggle: (Boolean) -> Unit)`:
     - Shows `rowDeletePermanent` (`VISIBLE`), resets `cbDeletePermanent.isChecked = false` and `rowDeletePermanent.isSelected = false`.
     - Mobile: attaches `setOnCheckedChangeListener` on `cbDeletePermanent` and `setOnClickListener` on `rowDeletePermanent` to toggle.
     - TV: attaches `setOnClickListener` on `rowDeletePermanent` to flip `checked`, sync `cbDeletePermanent.isChecked` and `rowDeletePermanent.isSelected`, update `contentDescription`/checked accessibility state, and invoke `onToggle(checked)`.
     - Returns a getter `() -> Boolean` (or updates a local `var forcePermanent = false` flag).
  3. Update `showDeleteConfirmDialog`:
     - Change `onConfirm: () -> Unit` to `onConfirm: (forcePermanent: Boolean) -> Unit`.
     - When `classification.isAllRecycleBin`: bind the toggle; when toggled ON, switch `txtTitle`, `txtDeleteMessage` (via `buildPermanentDeleteMessage`), and `btnDeleteConfirm` to permanent delete wording; when toggled OFF, revert back to `move_to_bin`, `recycle_bin_move_confirm`, `move_to_bin`.
     - When `classification.isMixed` or `classification.isAllPermanentDelete`: ensure `rowDeletePermanent` stays `GONE`.
     - Confirm listener calls `onConfirm(forcePermanent)`.
  4. Update `deleteLocalItemsWithRules(context, items, forcePermanent: Boolean = false)` (line 261):
     - When `forcePermanent == true`, skip recycling and route all items directly into `permanentItems`.
  5. Update `deleteNetworkItemsWithRules(context, share, items, forcePermanent: Boolean = false)` (line 343):
     - When `forcePermanent == true`, skip recycling and route all items directly into `permanentItems`.

---

### 4. Callers of `DeleteFlowDialogHelper`
Update each caller to accept `forcePermanent` from `onConfirm` and pass it into execution:

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` (lines 4431–4503)
- `onConfirm = { forcePermanent -> performDelete(selected, forcePermanent) }`
- Add `forcePermanent: Boolean = false` to `performDelete(filesToDelete, forcePermanent = false)`.
- If `forcePermanent`, set `permItems = filesToDelete` (so the deletion progress dialog appears for large permanent deletions just like normal permanent delete).
- Pass `forcePermanent` to `deleteLocalItemsWithRules(...)`.
- Existing `if (movedTrashIds.isNotEmpty())` guard already suppresses the Recycle Bin Undo snackbar when `forcePermanent == true`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` (lines 5489–5550)
- `onConfirm = { forcePermanent -> performNetworkDelete(selected, forcePermanent) }`
- Add `forcePermanent: Boolean = false` to `performNetworkDelete(items, forcePermanent = false)`.
- If `forcePermanent`, set `showProgress = items.isNotEmpty()`.
- Pass `forcePermanent` to `deleteNetworkItemsWithRules(...)`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt` (lines 2723–2779)
- `onConfirm = { forcePermanent -> performNetworkDelete(selected, forcePermanent) }`
- Add `forcePermanent: Boolean = false` to `performNetworkDelete(items, forcePermanent = false)`.
- Pass `forcePermanent` to `deleteNetworkItemsWithRules(...)`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt` (lines 2325–2338, 2430–2443)
- Pass `forcePermanent` into `executeTabbedLocalDelete(fragment, files, forcePermanent)` and `executeTabbedNetworkDelete(fragment, share, files, forcePermanent)`.
- Forward `forcePermanent` to `deleteLocalItemsWithRules(...)` / `deleteNetworkItemsWithRules(...)`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt` (lines 1405–1488)
- Pass `forcePermanent` into `performDelete(netFiles/localFiles, source, forcePermanent)`.
- Forward `forcePermanent` to `deleteNetworkItemsWithRules(...)` / `deleteLocalItemsWithRules(...)`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaGalleryActivity.kt` (lines 1533–1541)
- Forward `forcePermanent` into `deleteLocalItemsWithRules(this@MediaGalleryActivity, files, forcePermanent)`.

---

### 5. Standalone Viewer & Slideshow Delete Dialogs
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt` (lines 1532–1573)
- When `recycleEnabled` is true, use `DeleteFlowDialogHelper.bindPermanentDeleteToggle(...)` to show the toggle and dynamically switch `txtTitle`, `txtDeleteMessage` (`recycle_bin_move_confirm(1)` <-> `delete_message_single_item(fileName)`), and `btnDeleteConfirm`.
- Pass `recycleEnabled && !forcePermanent` into `performDeleteLocal(file, position, shouldRecycle)`.
- Existing feedback on line 1597 already switches between `item_moved_to_recycle_bin` and `item_deleted`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ViewerFileActionsHelper.kt` (lines 629–680)
- When `recycleEnabled` is true, use `DeleteFlowDialogHelper.bindPermanentDeleteToggle(...)` to show the toggle and dynamically switch `txtTitle`, `txtDeleteMessage`, and `btnDeleteConfirm`.
- Compute `val shouldRecycle = recycleEnabled && !forcePermanent` when confirm is tapped.
- Use `shouldRecycle` in the IO deletion block.
- Update the success toast (line 673) so `shouldRecycle == true` shows `R.string.item_moved_to_recycle_bin` and `shouldRecycle == false` shows `R.string.delete_success` (fixing a pre-existing mismatch and matching FR-10).

## Data Model
No database schema changes, no new SharedPreferences keys, and no settings backup registrations (the toggle is strictly ephemeral per-dialog state).

## Dependencies
None — uses existing `MaterialCheckBox`, `selector_tv_button`, `tv_button_text_selector`, and existing string resources.

## Test Plan
- **Unit / Build Verification:**
  - Compile debug variant(s) via Gradle to verify all updated `showDeleteConfirmDialog` call sites compile cleanly across mobile and TV code paths.
  - Run `python -u translate_strings.py verify` after adding `delete_permanently_checkbox`.
- **Manual / On-Device Verification (Mobile & Android TV):**
  - **FR-01 / FR-02:** With Recycle Bin enabled, open Delete dialog → verify **"Delete permanently"** toggle is visible and unchecked. Check it, cancel or delete, reopen → verify it resets to unchecked.
  - **FR-03 / FR-04:** Check toggle → verify title (`"Delete permanently?"`), message (warning with item count/name), and button (`"Delete Forever"`) update immediately. Uncheck → verify all three revert to `"Move to Bin"` wording.
  - **FR-05 / FR-06 / FR-10:** Confirm with toggle checked → item is permanently deleted (not in Recycle Bin, no Undo snackbar). Confirm with toggle unchecked → item moves to Recycle Bin (Undo snackbar shown).
  - **FR-07:** Verify global Recycle Bin setting and per-folder delete rules remain unchanged after using the toggle.
  - **FR-08:** Verify across Standalone File Browser, Tabbed Browser, Twin Window, Network Browser (standalone & tabbed), Media Gallery, Media Viewer, and Slideshow.
  - **FR-09:** With Recycle Bin disabled (or a permanent-delete folder rule), verify toggle is hidden.
  - **FR-12 (Android TV):** Verify D-pad Up/Down navigation between toggle, Cancel, and Confirm. Verify Focused (yellow fill + dark text/checkbox), Checked Unfocused (accent tint + 2dp accent border + white text/checkbox), and Unfocused Unchecked (frosted glass + visible border + white text/checkbox) states, including with Colorblind Palette enabled.
  - **Regression Check:** Open a non-Recycle-Bin dialog that shares `dialog_file_delete_confirm(_tv)` (e.g., Recycle Bin clear confirmation or Folder Delete Rules removal) and verify the toggle row stays hidden.

## Risks & Mitigations
- **Risk:** Other dialogs reusing `dialog_file_delete_confirm(_tv)` accidentally display the checkbox.
  - **Mitigation:** `rowDeletePermanent` defaults to `android:visibility="gone"` in both XML layouts and is only set `VISIBLE` inside `bindPermanentDeleteToggle` when Recycle Bin mode is active.
- **Risk:** On Android TV, a nested focusable `CheckBox` inside a focusable `LinearLayout` splits D-pad focus and breaks single-press toggling.
  - **Mitigation:** Set `focusable="false"`, `clickable="false"`, and `duplicateParentState="true"` on the inner `CheckBox` and `TextView`; only the outer `rowDeletePermanent` receives D-pad focus and click events, syncing `cbDeletePermanent.isChecked` and `rowDeletePermanent.isSelected` together.
- **Risk:** Calling `performDelete` with `forcePermanent = true` forgets to show the progress dialog for large folders or shows an Undo snackbar.
  - **Mitigation:** Update `permItems`/`showProgress` calculation when `forcePermanent == true`. Undo snackbars are already gated on `movedTrashIds.isNotEmpty()`, which is empty when `forcePermanent == true`.
