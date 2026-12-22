# Task List: One-Time Permanent Delete Toggle in Recycle Bin Confirmation Dialog

## Setup
- [ ] [T001] [P] Add `delete_permanently_checkbox` (`"Delete permanently"`) string resource to `app/src/main/res/values/strings.xml` — required by both dialog layouts before helper/UI edits. (No existing strings are modified.)
- [ ] [T002] Verify no resource overrides exist for `dialog_file_delete_confirm.xml` or `dialog_file_delete_confirm_tv.xml` across `app/src/*/res/` (`foss`, `tv`, `amazon`, `google`).

## Foundation
- [ ] [T003] [P] Add hidden-by-default (`android:visibility="gone"`) `rowDeletePermanent` + `MaterialCheckBox` (`@+id/cbDeletePermanent`) to `app/src/main/res/layout/dialog_file_delete_confirm.xml` (Mobile), reducing `txtDeleteMessage` bottom margin from `24dp` to `16dp`.
- [ ] [T004] [P] Add hidden-by-default (`android:visibility="gone"`) focusable `rowDeletePermanent` (`@drawable/selector_tv_button`) with non-focusable `CheckBox` (`@+id/cbDeletePermanent`) and `TextView` (`@+id/txtDeletePermanentLabel`, `duplicateParentState="true"`, `@color/tv_button_text_selector`) to `app/src/main/res/layout/dialog_file_delete_confirm_tv.xml` (Android TV), reducing `txtDeleteMessage` bottom margin from `26dp` to `16dp`.
- [ ] [T005] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/DeleteFlowDialogHelper.kt` to:
  - Extract `buildPermanentDeleteMessage(...)`.
  - Add `bindPermanentDeleteToggle(dialogView, isTv, onToggle): () -> Boolean` (always resets unchecked, syncs `rowDeletePermanent.isSelected` on TV, does not jump focus when toggled).
  - Change `showDeleteConfirmDialog`'s `onConfirm` to `(forcePermanent: Boolean) -> Unit`, showing the toggle only when `classification.isAllRecycleBin` (hidden for `isMixed` and `isAllPermanentDelete`), dynamically swapping title/message/button (`R.string.delete_confirm` `"Delete Forever"`).
  - Add `forcePermanent: Boolean = false` to `deleteLocalItemsWithRules(...)` and `deleteNetworkItemsWithRules(...)` to bypass Recycle Bin when `true`.

## Feature Implementation
- [ ] [T006] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` (`showDeleteConfirmDialog` call and `performDelete`) to forward `forcePermanent` and treat all items as permanent for the deletion progress dialog when `forcePermanent == true`.
- [ ] [T007] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` (`showDeleteConfirmDialog` call and `performNetworkDelete`) to forward `forcePermanent` and show the deletion progress dialog when `forcePermanent == true`.
- [ ] [T008] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt` (`showDeleteConfirmDialog` call and `performNetworkDelete`) to forward `forcePermanent`.
- [ ] [T009] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt` (`executeTabbedLocalDelete` and `executeTabbedNetworkDelete` call sites and methods) to forward `forcePermanent`.
- [ ] [T010] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt` (local and network `showDeleteConfirmDialog` calls and `performDelete`) to forward `forcePermanent`.
- [ ] [T011] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaGalleryActivity.kt` (`confirmAndDelete`) to forward `forcePermanent` into `deleteLocalItemsWithRules`.
- [ ] [T012] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt` (`showDeleteConfirmDialog` / `performDeleteLocal`) to bind the permanent delete toggle when `recycleEnabled` is true and pass `recycleEnabled && !forcePermanent`.
- [ ] [T013] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ViewerFileActionsHelper.kt` (`showLocalDeleteDialog`) to bind the permanent delete toggle when `recycleEnabled` is true, compute `shouldRecycle = recycleEnabled && !forcePermanent`, and show `R.string.item_moved_to_recycle_bin` vs `R.string.delete_success`.

## Polish & Testing
- [ ] [T014] Update `CHANGELOG.md` with a batched entry under the current top version header (no version bump).
- [ ] [T015] Verify compilation with `./gradlew assembleMobileGoogleDebug` (single variant).
- [ ] [T016] Run `python -u translate_strings.py verify` to sync translations
