# Code Review: Customize Player Controls — Drag Reorder, Live Preview & Full Control Enforcement

## Summary
The implementation cleanly separates the 20-action catalog (`PlayerActionCatalog`), pure config logic (`PlayerButtonConfig`), pinned-header + `RecyclerView` panel support (`BasePlayerPanelDialog`), adapter/customizer (`PlayerLayoutSlotAdapter`, `PlayerLayoutCustomizerDialog`), and unified player strip (`UFMPlayerActivity`). However, parallel code review identified **9 Major** findings (around TV D-pad focus routing, drag `onMove` allocations/I/O, stray `setupDualEngineViews()` calls, SVG side-dock visibility & `btnAudioTrack.isEnabled`, TV `ACTION_SCREENSHOT`, and audio/video action gating) and **10 Minor** findings that should be resolved before merge.

## Findings

### 🔴 Critical
None found.

### 🟠 Major
1. **[BasePlayerPanelDialog.kt:113-122, 196-205]** `findFirstFocusable(recycler)` can return the `RecyclerView` container itself (since `RecyclerView` is focusable by default) instead of the first focusable item row (`rowToggleArea`) on Android TV. — *Suggested fix: When `view is RecyclerView`, recurse into its children first rather than returning the `RecyclerView` itself.*
2. **[PlayerLayoutSlotAdapter.kt:131-153]** In TV reorder mode, `btnTvReorder`'s `OnKeyListener` does not consume `DPAD_LEFT` / `DPAD_RIGHT`, allowing focus to escape to `rowToggleArea` while `reorderingActionId` remains active. — *Suggested fix: Consume `KEYCODE_DPAD_LEFT` and `KEYCODE_DPAD_RIGHT` while `reorderingActionId == slot.actionId`.*
3. **[PlayerLayoutCustomizerDialog.kt:128-144]** `ItemTouchHelper.onMove()` performs `PlayerButtonConfig.save(...)` (SharedPreferences I/O), `renderPreview()` (view removal/re-inflation), and `onLayoutChanged?.invoke(...)` on every intermediate row swap during a drag. — *Suggested fix: Only swap adapter items and update in-memory `slots` in `onMove()`, and persist + rebuild preview + notify player once in `clearView()`.*
4. **[UFMPlayerActivity.kt:1216, 2518, 3413]** Stray `setupDualEngineViews()` calls in `onCreate` (SVG branch), `detectAndUpdateTracks()`, and `loadSvgFile()` clear `extraActionButtons`, rebind listeners, and reset `activeAspectMode` mid-playback. — *Suggested fix: Remove those 3 redundant `setupDualEngineViews()` calls and only initialize `activeAspectMode` once on startup.*
5. **[UFMPlayerActivity.kt:3546-3560, 4309-4318]** `applyConfiguredButtonVisibility()` hides `sideControlsLayout` when non-SVG controls move to `customizableControlsStrip`, and `updateSvgControlsVisibility(true)` never sets `sideControlsLayout?.visibility = View.VISIBLE` when SVG controls are shown. — *Suggested fix: Explicitly set `sideControlsLayout?.visibility = View.VISIBLE` in `updateSvgControlsVisibility(true)` and re-run `applyConfiguredButtonVisibility()` after `svgPlayerView` becomes visible.*
6. **[UFMPlayerActivity.kt:1219, 3416, 3560-3576]** `btnAudioTrack.isEnabled = false` is set for SVG playback but never reset to `true` in `updateSvgControlsVisibility(false)`. — *Suggested fix: Set `btnAudioTrack.isEnabled = true` in `updateSvgControlsVisibility(false)`.*
7. **[activity_ufm_player_tv.xml:187-296, 465, 500 & UFMPlayerActivity.kt:4277-4306]** After moving side-dock buttons into horizontal `customizableControlsStrip`, stale `nextFocusDown` on moved buttons and `nextFocusLeft="@+id/btnAudioTrack"` on `seekBar`/`btnPrev` misroute TV D-pad navigation, and transport buttons lack `nextFocusDown` into the strip. — *Suggested fix: Clear `nextFocusDownId = View.NO_ID` on strip buttons, wire transport `nextFocusDownId` to the strip, and remove stale `nextFocusLeft="@+id/btnAudioTrack"` on `seekBar`/`btnPrev`.*
8. **[UFMPlayerActivity.kt:4326 & activity_ufm_player_tv.xml]** `ACTION_SCREENSHOT` is in `PROFILE_TV` defaults, but `btnScreenshot` is absent from `activity_ufm_player_tv.xml` and `resolveButtonForAction()` returns `null` instead of `getOrCreateExtraActionButton(ACTION_SCREENSHOT)`. — *Suggested fix: Add `ACTION_SCREENSHOT` to `dispatchExtraPlayerAction()` and fall back to `getOrCreateExtraActionButton(actionId)` in `resolveButtonForAction()`.*
9. **[UFMPlayerActivity.kt:613-661, 4263-4271]** Video-only actions (`ACTION_ASPECT`, `ACTION_CHAPTERS`, `ACTION_VIDEO_TUNING`, `ACTION_SHADERS`, `ACTION_FRAME_STEP`, `ACTION_SCREENSHOT`) are not gated on `isVideo && !isSvg`, and the audio branch of `onTrackChanged()` does not call `applyConfiguredButtonVisibility()`. — *Suggested fix: Gate video-only actions on `isVideo && !isSvg` and call `applyConfiguredButtonVisibility()` in the audio branch of `onTrackChanged()`.*

### 🟡 Minor
1. **[PlayerLayoutSlotAdapter.kt:42-46 & PlayerLayoutCustomizerDialog.kt:183]** `submitList` calls `notifyDataSetChanged()` instead of targeted `notifyItemChanged(idx)` / `DiffUtil`.
2. **[BasePlayerPanelDialog.kt:74-77]** `onCreateView` still inflates and invokes `buildPinnedHeader`/`buildContent` after `dismissAllowingStateLoss()` when `savedInstanceState != null`.
3. **[PlayerLayoutSlotAdapter.kt:156-158 & item_player_layout_slot.xml:8-10]** Enabled Mobile rows swap to `bg_chip_selected` (12dp radius, no ripple/focus) instead of a 16dp-radius ripple/selector matching `bg_reindex_option_card`.
4. **[PlayerLayoutCustomizerDialog.kt:49-56]** Tapping the already-active Mobile profile chip redundantly reloads `slots`.
5. **[PlayerButtonConfig.kt:173-181]** `moveTo` early-return when `target == fromIndex` skips `enforceProtection` and redundantly maps `order` before `enforceProtection`.
6. **[PlayerButtonConfigTest.kt:1-83]** Missing edge-case tests for `decode` (null/empty/malformed/partial JSON), out-of-bounds `fromIndex` in `moveTo`, and `enforceProtection`.
7. **[activity_ufm_player.xml:361-367, 405-421]** `btnNext`, `btnShuffle`, and `btnRepeat` in portrait layout lack `android:contentDescription` (existing omission).
8. **[layout-land/activity_ufm_player.xml:278, 290 & activity_ufm_player_tv.xml:248, 264]** Hardcoded English `contentDescription` (`"Repeat"`, `"Shuffle"`) instead of `@string/repeat` and `@string/icon_media_shuffle`.
9. **[UFMPlayerActivity.kt:4236-4246]** `strip == null` fallback only updates 5 of 20 buttons.
10. **[UFMPlayerActivity.kt:4286-4288]** `TypedValue()` resolved inside loop on Mobile instead of once before the loop.

### 🔵 Suggestions
- **`BasePlayerPanelDialog.kt:151-155, 174-180`:** Cap `panelRecyclerView` height only when measured height exceeds `capPx` (like `panelScrollView`) and use `as? LinearLayout.LayoutParams`.
- **`UFMPlayerActivity.kt:1457`:** Remove redundant `applyConfiguredButtonVisibility()` in `onConfigurationChanged` `MPV_PRO` branch since `initViews()` -> `setupDualEngineViews()` already calls it.

## Checklist Coverage
- **Clean:** `PlayerActionCatalog` 20-action mapping, `PlayerButtonConfig` plain-JUnit safety (zero `android.util.Log`), `UFMStandard` glass dialog styling, TV 3-state/colorblind selectors (`selector_tv_button`, `tv_button_text_selector`), `onDestroyView` adapter/touch-helper cleanup, flavour resource check, and `translate_strings.py verify` pass.
- **Findings in:** TV focus routing, drag `onMove` I/O, `UFMPlayerActivity` SVG/Audio/TV edge cases, and unit test edge cases.

## Verdict
**Needs changes before merge** (9 Major, 10 Minor).
