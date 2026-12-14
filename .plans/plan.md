# Implementation Plan: Customize Player Controls — Drag Reorder, Live Preview & Full Control Enforcement

## Goals
Implement all requirements from [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
1. Remove the per-item "Move Up" / "Move Down" buttons in `PlayerLayoutCustomizerDialog`.
2. Add a pinned **Live Layout Preview** horizontal icon bar at the top of `PlayerLayoutCustomizerDialog` showing only currently enabled (and protected) controls in their exact order, updating immediately on drag/reorder, toggle, profile switch, and reset.
3. Implement **touch drag-and-drop** reordering via a dedicated drag handle on Mobile (`RecyclerView` + `ItemTouchHelper`), while tapping the row toggles visibility (except `PROTECTED_ACTIONS`).
4. Implement **Android TV D-pad reorder mode** via a focusable Reorder icon button on each TV row (click to enter D-pad Up/Down move mode, click or Back to confirm/drop), compliant with Android TV Focused (yellow/colorblind highlight + dark text/icons), Selected/Reordering (accent surface + 2dp border + white text/icons), and Unfocused (frosted glass + bright white text/icons) states.
5. Enforce **all 20 `PlayerButtonConfig` actions** (both visibility and exact order) in `UFMPlayerActivity` across Mobile Portrait, Mobile Landscape, and Android TV in a horizontal scrollable customizable control bar/strip, fixing bugs where Repeat, Shuffle, Subtitles, Audio Track, and the 10 quick-menu actions ignored `PlayerButtonConfig`.

## Architecture Overview
- **Shared Action Catalog (`PlayerActionCatalog.kt`):** A single mapping from each `PlayerButtonConfig.ACTION_*` constant (all 20) to its `@StringRes` label and `@DrawableRes` icon, shared by `PlayerLayoutCustomizerDialog` (row icons + live preview bar) and `UFMPlayerActivity` (dynamic player control buttons).
- **Pinned Header + Native RecyclerView Body in `BasePlayerPanelDialog`:** Add an optional `panelPinnedHeaderContainer` (above the scrollable area) and an optional `panelRecyclerView` (sibling to `panelScrollView`, `layout_weight=1`) to `dialog_player_panel.xml` and `dialog_player_panel_tv.xml` so `ItemTouchHelper` has native `RecyclerView` scrolling and edge auto-scroll without `NestedScrollView` conflicts, while keeping all existing `BasePlayerPanelDialog` subclasses untouched.
- **Adapter-Driven Customizer (`PlayerLayoutCustomizerDialog` + `PlayerLayoutSlotAdapter`):**
  - Pinned header holds the Mobile Portrait/Landscape profile chips and the **Live Layout Preview** `HorizontalScrollView` strip (compact icon-only buttons matching player overlay icons).
  - `RecyclerView` renders compact rows:
    - **Mobile:** `[Action Icon] [Title + Enabled/Disabled/Always Visible subtitle] [Drag Handle (ic_drag_handle)]`. Touching the drag handle starts `ItemTouchHelper.startDrag(holder)`; tapping the row toggles visibility.
    - **Android TV:** `[Action Icon] [Title + Status] [Focusable Reorder Button]`. Clicking the row toggles visibility; clicking the Reorder button enters D-pad reorder mode for that item (intercepting `KEYCODE_DPAD_UP`/`DOWN` to move the item one slot and `KEYCODE_DPAD_CENTER`/`ENTER`/`BACK` to exit reorder mode).
- **Full Player Enforcement (`UFMPlayerActivity`):**
  - Replace hardcoded/partial visibility checks in `applyConfiguredButtonVisibility()` with full slot-ordered rendering into a horizontal scrollable customizable controls strip (`HorizontalScrollView` + `LinearLayout`), reusing existing `ImageButton` instances (`btnQuickMenu`, `btnScreenLock`, `btnRotateScreen`, `btnAspectMode`, `btnScreenshot`, `btnSettings`, `btnShuffle`, `btnRepeat`, `btnAudioTrack`, `btnSubtitles`) and creating/caching `ImageButton` instances for the 10 additional actions (`ACTION_SPEED`, `ACTION_CHAPTERS`, `ACTION_DELAY_SYNC`, `ACTION_AB_LOOP`, `ACTION_FRAME_STEP`, `ACTION_VIDEO_TUNING`, `ACTION_AUDIO_TUNING`, `ACTION_SHADERS`, `ACTION_SLEEP_TIMER`, `ACTION_HISTORY`).
  - Gate `updateSvgControlsVisibility(false)` and subtitle/audio visibility helpers so they never force-show buttons that the user disabled in `PlayerButtonConfig`.

## Files to Create
### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/tools/PlayerActionCatalog.kt`
- **What:** Maps each of the 20 `PlayerButtonConfig.ACTION_*` IDs to `@StringRes titleRes` and `@DrawableRes iconRes`.
- **Key details:** Plain-Kotlin object; uses existing drawables (`ic_player_more`, `ic_subtitles`, `ic_audio_track`, `ic_player_aspect`, `ic_speed`, `ic_player_lock`, `ic_player_rotate`, `ic_repeat`, `ic_shuffle`, `ic_gear`, `ic_player_chapters`, `ic_sync`, `ic_player_ab_loop`, `ic_player_frame_step`, `ic_player_screenshot`, `ic_player_tuning`, `ic_player_eq`, `ic_player_shaders`, `ic_player_sleep_timer`, `ic_player_history`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerLayoutSlotAdapter.kt`
- **What:** `RecyclerView.Adapter` for `PlayerLayoutCustomizerDialog` supporting both Mobile drag-and-drop (`ItemTouchHelper` handle) and Android TV D-pad reorder mode.
- **Key details:**
  - Tracks `reorderingActionId: String?` on TV.
  - Binds row focus/selected/reordering/unfocused states using `selector_tv_button` and `tv_button_text_selector` on TV (preserving Colorblind Palette attributes `?attr/ufmFocusFill`, `?attr/ufmFocusAccent`, `?attr/ufmFocusAccentSurface`, `@drawable/ufm_focus_marker_bar`).
  - Exposes `onRowToggle(actionId)`, `onStartDrag(viewHolder)`, `onToggleTvReorder(actionId)`, and `onTvMove(actionId, delta)`.

### `app/src/main/res/layout/item_player_layout_slot.xml` & `app/src/main/res/layout/item_player_layout_slot_tv.xml`
- **What:** Compact row layouts for Mobile (frosted card + icon + title/status + `ic_drag_handle`) and Android TV (`selector_tv_button` row + icon + title/status + focusable Reorder button).

## Files to Modify
### `app/src/main/res/layout/dialog_player_panel.xml` & `app/src/main/res/layout/dialog_player_panel_tv.xml`
- **What:** Add `panelPinnedHeaderContainer` (`LinearLayout`, `visibility="gone"`) above `panelScrollView`, and `panelRecyclerView` (`RecyclerView`, `layout_height="0dp"`, `layout_weight="1"`, `visibility="gone"`) as a sibling to `panelScrollView`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/BasePlayerPanelDialog.kt`
- **What:** Add optional `protected open fun useRecyclerViewBody(): Boolean = false` and `protected open fun buildPinnedHeader(headerContainer: LinearLayout) {}` plus `protected fun getRecyclerView(): RecyclerView?`.
- **Key details:** When `useRecyclerViewBody()` is `true`, hide `panelScrollView` and show `panelRecyclerView`; when `buildPinnedHeader` adds children, set `panelPinnedHeaderContainer.visibility = View.VISIBLE`. On TV, keep initial focus on first focusable in pinned header / recycler / footer / close button.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerLayoutCustomizerDialog.kt`
- **What:** Replace `addActionRow` + `Move Up`/`Move Down` `addChipRow` loop with:
  1. `buildPinnedHeader`: Mobile Portrait/Landscape chips + **Live Layout Preview** horizontal icon strip (`HorizontalScrollView` + `LinearLayout`) rendering icon-only `ImageButton`/`ImageView` items for every `slot.visible == true` in `slots` order.
  2. `RecyclerView` + `PlayerLayoutSlotAdapter` + `ItemTouchHelper` (on Mobile, `ItemTouchHelper.UP or ItemTouchHelper.DOWN`, calling `PlayerButtonConfig.reorder(...)` or swapping in `slots`, updating the live preview bar on every `onMove`, and persisting via `PlayerButtonConfig.save` + `onLayoutChanged`).
  3. On TV, D-pad `KEYCODE_DPAD_UP`/`DOWN` moves the active `reorderingActionId` item one slot, updates the live preview bar, and `KEYCODE_DPAD_CENTER`/`ENTER`/`BACK` exits reorder mode and persists.
  4. Reset to Default updates both the adapter and the live preview bar.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/tools/PlayerButtonConfig.kt`
- **What:** Add a pure helper `moveTo(slots: List<PlayerButtonSlot>, fromIndex: Int, toIndex: Int): List<PlayerButtonSlot>` (plain-JUnit safe, re-indexes `order` and enforces protection) for drag-and-drop moves.

### `app/src/main/res/layout/activity_ufm_player.xml`, `app/src/main/res/layout-land/activity_ufm_player.xml`, `app/src/main/res/layout/activity_ufm_player_tv.xml`
- **What:** Wrap/provide a `HorizontalScrollView` (`@+id/customizableControlsScroll`) containing `@+id/customizableControlsStrip` (`LinearLayout`, horizontal) in all three layouts so enabled player controls render in exact `PlayerButtonConfig` order and scroll horizontally if many are enabled.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt`
- **What:**
  1. Update `applyConfiguredButtonVisibility()` (renamed/expanded to `applyConfiguredButtonLayout()`) to read `PlayerButtonConfig.load(this, profile)` in `order` sequence, map all 20 `ACTION_*` IDs (reusing the 10 existing `ImageButton` views and lazily creating/caching `ImageButton` views for the 10 additional actions wired to `showSpeedSheet()`, `openChapterPickerDialog()`, `openDelaySyncDialog()`, `toggleAbLoop()`, `activeVideoEngine?.stepFrameForward()`, `openVideoTuningDialog()`, `openAudioTuningDialog()`, `openShaderManagerDialog()`, `openSleepTimerDialog()`, `openPlaybackHistoryDialog()`), and place only enabled (and contextually valid, e.g. non-SVG / non-vault) buttons into `customizableControlsStrip` in exact configured order.
  2. Fix `updateSvgControlsVisibility(false)` (`:3556-3562`) and subtitle visibility calls (`:662`, `:1452`) so they respect `PlayerButtonConfig` instead of force-showing disabled `btnRepeat`, `btnShuffle`, `btnSubtitles`, or `btnAudioTrack`.
  3. On TV, keep `tv_button_selector` + `selector_tv_icon_tint_yellow` and focusability on every button in `customizableControlsStrip`.

### `app/src/main/res/values/strings.xml` (and non-English `values-*/strings.xml` if needed)
- **What:** Add new strings for drag handle content description, TV reorder button/hint ("Press Up/Down to move, Select to drop"), and live preview label ("Layout Preview"). Do not modify existing English strings unless necessary; if any existing English string is modified, delete its key from all `values-*/strings.xml`. Run `python -u translate_strings.py verify` if new strings are added.

## Data Model
- `PlayerButtonSlot(actionId: String, visible: Boolean, order: Int)` remains unchanged.
- `PlayerPreferencesManager` keys (`player_buttons_portrait`, `player_buttons_landscape`, `player_buttons_tv`) remain unchanged, preserving existing user configs and `SettingsBackupManager` compatibility.

## Dependencies
- None (uses existing `androidx.recyclerview.widget.RecyclerView` and `androidx.recyclerview.widget.ItemTouchHelper` already used across the app).

## Test Plan
- **Unit Tests:** Extend `PlayerButtonConfigTest.kt` to cover `moveTo(slots, fromIndex, toIndex)` (forward, backward, out-of-bounds clamping, protected action preservation) and run `./gradlew testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonConfigTest"`.
- **Compile Check:** Run `./gradlew compileGoogleDebugKotlin` (and `compileFossDebugKotlin` if applicable).
- **String Verification:** Run `python -u translate_strings.py verify` if any strings are added.
- **Manual Verification:**
  1. Mobile Portrait & Landscape: Open Customize Player Controls, verify no Move Up/Down buttons, verify top live preview updates on drag-and-drop, tap toggle, profile switch, and Reset to Default.
  2. Disable `Repeat` (and other controls like `Shuffle`, `Subtitles`, `Audio Track`), enable `Sleep Timer` / `Speed` / `Chapters`, reorder them, and verify the live player overlay reflects the exact visibility and order.
  3. Android TV: Verify D-pad reorder mode (focus Reorder button, press Up/Down to move, Select/Back to drop) and Focused / Selected / Unfocused visual states + Colorblind Palette.

## Risks & Mitigations
- **Risk:** `UFMPlayerActivity` forces `btnRepeat`/`btnShuffle`/`btnSubtitles`/`btnAudioTrack` visible on audio/video/SVG transitions → **Mitigation:** Centralize visibility gating through `applyConfiguredButtonLayout()` and check `isActionConfiguredVisible(actionId)` at every state-transition call site.
- **Risk:** TV D-pad focus jumps out of the row while moving items in `RecyclerView` → **Mitigation:** Re-request focus on the moved item's Reorder button after `notifyItemMoved` / `post` when in TV reorder mode, and intercept `DPAD_UP`/`DPAD_DOWN`/`DPAD_CENTER`/`BACK` on the active view.
- **Risk:** `NestedScrollView` intercepts drag gestures → **Mitigation:** Use a sibling `RecyclerView` in `dialog_player_panel*.xml` instead of nesting `RecyclerView` inside `NestedScrollView`.
