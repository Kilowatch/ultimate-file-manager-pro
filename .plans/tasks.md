# Task List: Customize Player Controls — Drag Reorder, Live Preview & Full Control Enforcement

## Setup
- [x] [T001] Add new English string resources in `app/src/main/res/values/strings.xml` for Live Layout Preview header (`player_layout_preview`), drag handle content description (`player_drag_to_reorder`), TV reorder action (`player_tv_reorder`), and TV reorder mode hint (`player_tv_reorder_hint`), without modifying existing English string keys.

## Foundation
- [x] [T002] [P] Add `moveTo(slots: List<PlayerButtonSlot>, fromIndex: Int, toIndex: Int): List<PlayerButtonSlot>` to `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/tools/PlayerButtonConfig.kt` (plain-JUnit safe, bounds-clamped, re-indexed, `enforceProtection` applied) — blocking for drag-and-drop and unit tests.
- [x] [T003] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/tools/PlayerActionCatalog.kt` mapping all 20 `PlayerButtonConfig.ACTION_*` constants to their `@StringRes titleRes` and `@DrawableRes iconRes` — shared by the customizer preview/list and `UFMPlayerActivity`.
- [x] [T004] Add `panelPinnedHeaderContainer` (`LinearLayout`, `visibility="gone"`) and sibling `panelRecyclerView` (`RecyclerView`, `layout_weight="1"`, `visibility="gone"`) to `app/src/main/res/layout/dialog_player_panel.xml` and `app/src/main/res/layout/dialog_player_panel_tv.xml`.
- [x] [T005] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/BasePlayerPanelDialog.kt` to support `useRecyclerViewBody()`, `buildPinnedHeader(headerContainer)`, and `getRecyclerView()` while preserving existing `NestedScrollView` behavior for all other panel dialogs.

## Feature Implementation
- [x] [T006] Create compact slot row layouts `app/src/main/res/layout/item_player_layout_slot.xml` (Mobile: icon, title/status, `ic_drag_handle`) and `app/src/main/res/layout/item_player_layout_slot_tv.xml` (Android TV: `selector_tv_button`, `tv_button_text_selector`, Colorblind Palette attributes, icon, title/status, focusable Reorder button).
- [x] [T007] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerLayoutSlotAdapter.kt` supporting Mobile drag-handle `ItemTouchHelper.startDrag(holder)` and Android TV D-pad reorder mode (`KEYCODE_DPAD_UP`/`DOWN` to move, `DPAD_CENTER`/`ENTER`/`BACK` to confirm) with full Focused, Selected/Reordering, and Unfocused TV states.
- [x] [T008] [P] Refactor `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerLayoutCustomizerDialog.kt` to remove all "Move Up" / "Move Down" buttons, render the pinned **Live Layout Preview** horizontal icon strip in `buildPinnedHeader`, attach `ItemTouchHelper` on Mobile, wire TV D-pad reorder mode, and update the preview + persist immediately on every move, toggle, profile switch, and reset.
- [x] [T009] Update `app/src/main/res/layout/activity_ufm_player.xml`, `app/src/main/res/layout-land/activity_ufm_player.xml`, and `app/src/main/res/layout/activity_ufm_player_tv.xml` to include `customizableControlsScroll` (`HorizontalScrollView`) and `customizableControlsStrip` (`LinearLayout`) for rendering enabled controls in exact order.
- [x] [T010] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` to replace partial `applyConfiguredButtonVisibility()` with full 20-action `applyConfiguredButtonLayout()` into `customizableControlsStrip` (reusing the 10 existing `ImageButton` fields and lazily creating/caching `ImageButton`s for the 10 additional actions), and gate `updateSvgControlsVisibility(false)` and subtitle visibility calls by `PlayerButtonConfig` so disabled controls like Repeat never reappear.

## Polish & Testing
- [x] [T011] Verify no modified resources in `app/src/main/res/` are overridden in `app/src/foss/res/` or `app/src/tv/res/`.
- [x] [T012] Extend `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/tools/PlayerButtonConfigTest.kt` with unit tests for `moveTo(...)` (forward, backward, bounds clamping, protected action preservation) and run `./gradlew.bat testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonConfigTest"`.
- [x] [T013] Compile both variants one by one (`./gradlew.bat compileGoogleDebugKotlin` then `./gradlew.bat compileFossDebugKotlin`) and resolve any warnings/errors.
- [x] [T014] Run `python -u translate_strings.py verify` to sync translations.
