# Implementation Plan: Dynamic Twin Window Resizing (Mobile & Tablets)

## Goals
Implement continuous, dynamic resizing of both pane height (horizontal split) and pane width (vertical split) in Twin Window mode on mobile phones and tablets, fulfilling [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [GitHub Issue #86](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/86):
- Smooth, real-time drag-to-resize via a visible divider handle in both horizontal (`activity_twin_window.xml`) and vertical (`activity_twin_window_vertical.xml`) mobile layouts.
- Double-tap on the divider handle to animate back to a 50/50 split (`0.5f`).
- Clamped minimum/maximum bounds (~10%–90%, or minimum usable header size) so both pane headers remain accessible.
- Independent persistence of horizontal and vertical split ratios in `TwinWindowPreferenceManager` (automatically backed up/restored via `SettingsBackupManager`).
- Zero impact on Android TV (`activity_twin_window_tv.xml`, `activity_twin_window_horizontal_tv.xml`).

## Architecture Overview
1. **Pure-Kotlin Split Policy (`TwinWindowSplitPolicy`):**
   Extract ratio clamping, drag-delta-to-percent conversion, and dynamic min/max bound calculation into a pure-Kotlin object with no Android `Log` or framework dependencies so it can be unit-tested with plain JUnit 4.
2. **Preference Persistence (`TwinWindowPreferenceManager`):**
   Add `getSplitRatio(context, isVertical)` and `setSplitRatio(context, isVertical, ratio)` backed by `horizontal_split_ratio` and `vertical_split_ratio` keys in `twin_window_prefs` (using the existing `editAsync` single-thread `commit()` writer). Because `twin_window_prefs` is already registered in `SettingsBackupManager.kt` (lines 269 and 651), backup/restore works automatically without modifying `SettingsBackupManager.kt`.
3. **Mobile Layouts (`activity_twin_window.xml`, `activity_twin_window_vertical.xml`):**
   Keep `splitGuideline` and the `2dp` `divider` hairline, and add a centered `dividerHandle` (`FrameLayout` with a compact pill indicator using `@drawable/bg_drag_handle` / `@drawable/bg_edge_menu_handle` and `contentDescription`) constrained to `splitGuideline`. Using a centered pill handle (`96dp × 32dp` for horizontal, `32dp × 96dp` for vertical) provides a generous grab target without blocking the left/right toolbar buttons in `pane2`'s header.
4. **Touch, Double-Tap, Lifecycle & IME Handling (`TwinWindowActivity.kt`):**
   - Replace the 3-preset header swipe (`SwipeState`, `attachSwipeListener`, `onSwipeUp`, `onSwipeDown`, `applyState`) on mobile with `setupDividerResize()` attached to `dividerHandle`.
   - Use `GestureDetector` for `onDoubleTap` (animates to `0.5f` and persists) and raw pointer delta tracking on `ACTION_DOWN` / `ACTION_MOVE` / `ACTION_UP` / `ACTION_CANCEL` for lag-free real-time `splitGuideline` updates, persisting only when the gesture ends.
   - Restore the saved split ratio on `onCreate` (non-TV) and re-clamp on `onConfigurationChanged` (rotation, tablet/foldable resize).
   - Update IME visibility listener to also toggle `dividerHandle` visibility alongside `divider`, and update `collapsePanes()` to restore the saved split ratio instead of hardcoding `0.5f`.

## Files to Create
### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowSplitPolicy.kt` — Pure split ratio math & clamping
- **What:** Pure-Kotlin helper computing min/max bounds and clamped drag ratios.
- **Key details:**
  - `const val DEFAULT_RATIO = 0.5f`
  - `const val MIN_RATIO = 0.10f`
  - `const val MAX_RATIO = 0.90f`
  - `fun computeBounds(containerSizePx: Int, minPaneSizePx: Int): Pair<Float, Float>` — computes effective `[min, max]` clamped within `[0.10f, 0.45f]` and `[0.55f, 0.90f]` (falls back to `0.10f..0.90f` when `containerSizePx <= 0`).
  - `fun clampRatio(ratio: Float, minRatio: Float = MIN_RATIO, maxRatio: Float = MAX_RATIO): Float`
  - `fun applyDragDelta(startRatio: Float, deltaPx: Float, containerSizePx: Int, minRatio: Float = MIN_RATIO, maxRatio: Float = MAX_RATIO): Float`

### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowSplitPolicyTest.kt` — Plain JUnit 4 unit tests
- **What:** Unit tests for `TwinWindowSplitPolicy` (bounds calculation, clamping, drag delta math, zero/negative container fallback).

### `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/TwinWindowPreferenceManagerTest.kt` — Robolectric preference tests
- **What:** Tests verifying `getSplitRatio` defaults to `0.5f`, `setSplitRatio` persists horizontal and vertical ratios independently, and out-of-range values are clamped.

## Files to Modify
### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/TwinWindowPreferenceManager.kt`
- **What:** Add `KEY_HORIZONTAL_SPLIT_RATIO = "horizontal_split_ratio"` and `KEY_VERTICAL_SPLIT_RATIO = "vertical_split_ratio"`, plus `getSplitRatio(context: Context, isVertical: Boolean): Float` and `setSplitRatio(context: Context, isVertical: Boolean, ratio: Float)`.
- **Key details:** Clamps ratio to `[0.10f, 0.90f]` on read and write; persists via `editAsync` (`commit()` on background thread).

### `app/src/main/res/layout/activity_twin_window.xml`
- **What:** Add a centered `FrameLayout` (`@+id/dividerHandle`, `96dp × 32dp`) constrained to `splitGuideline` with a centered `40dp × 4dp` pill `View` (`@drawable/bg_drag_handle`) and `android:contentDescription="@string/twin_window_resize_handle_desc"`.

### `app/src/main/res/layout/activity_twin_window_vertical.xml`
- **What:** Add a centered `FrameLayout` (`@+id/dividerHandle`, `32dp × 96dp`) constrained to `splitGuideline` with a centered `4dp × 40dp` pill `View` (`@drawable/bg_drag_handle`) and `android:contentDescription="@string/twin_window_resize_handle_desc"`.

### `app/src/main/res/values/strings.xml`
- **What:** Add `twin_window_resize_handle_desc` string resource for accessibility (`"Drag to resize panes, double-tap to reset"`). (Followed by `python -u translate_strings.py verify` at the end of `/implement`.)

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt`
- **What:**
  - On non-TV (`!isTv`), apply saved split ratio from `TwinWindowPreferenceManager.getSplitRatio(this, isVerticalSplit)` to `splitGuideline` in `onCreate` and call `setupDividerResize(isVerticalSplit)`.
  - Remove `SwipeState`, `currentState`, `attachSwipeListener`, `onSwipeUp`, `onSwipeDown`, `applyState`, and the `FragmentLifecycleCallbacks` hook that attached header swipe listeners.
  - Implement `setupDividerResize(isVerticalSplit: Boolean)` on `R.id.dividerHandle` with `GestureDetector.SimpleOnGestureListener.onDoubleTap` (animates to `0.5f` and persists) and `ACTION_DOWN`/`ACTION_MOVE`/`ACTION_UP`/`ACTION_CANCEL` drag tracking using `TwinWindowSplitPolicy`.
  - Update the IME insets listener (lines 285–304) to also set `dividerHandle?.visibility = View.GONE / View.VISIBLE` alongside `divider`.
  - Update `collapsePanes()` (lines 832–834) to animate to the saved split ratio rather than hardcoded `0.5f`.
  - Override `onConfigurationChanged(newConfig: Configuration)` to re-clamp `splitGuideline` `guidePercent` after layout when orientation or tablet window size changes.

## Data Model
Two float keys added to existing `SharedPreferences` file `"twin_window_prefs"`:
- `"horizontal_split_ratio"`: `Float` in `[0.10f, 0.90f]`, default `0.5f`
- `"vertical_split_ratio"`: `Float` in `[0.10f, 0.90f]`, default `0.5f`

## Dependencies
None. Uses standard Android `ConstraintLayout` `Guideline`, `GestureDetector`, `ValueAnimator`, and existing JUnit 4 / Robolectric test dependencies.

## Test Plan
- **Unit Tests (JVM):**
  - `TwinWindowSplitPolicyTest`: verify `computeBounds`, `clampRatio`, and `applyDragDelta` for horizontal/vertical drags, extreme deltas, and invalid container sizes.
  - `TwinWindowPreferenceManagerTest`: verify default `0.5f`, independent horizontal/vertical persistence, and clamping.
- **Manual / Device Verification:**
  - Phone (Portrait & Landscape): Horizontal split drag, vertical split drag, double-tap reset, relaunch persistence, IME open/close, rotation.
  - Tablet: Vertical and horizontal split dragging across full width/height, multi-window resize.
  - Android TV: Verify TV Twin Window layouts and D-pad behavior are unchanged.

## Risks & Mitigations
- **Touch interception over `pane2` header:** A full-width `48dp` handle would overlap `pane2`'s left/right header buttons. → *Mitigation:* Use a centered `96dp × 32dp` (horizontal) / `32dp × 96dp` (vertical) handle positioned in the middle gap away from left/right header buttons.
- **Disk I/O stutter during drag:** Writing `SharedPreferences` on every `ACTION_MOVE` event could cause frame drops. → *Mitigation:* Update `Guideline` `guidePercent` in memory during `ACTION_MOVE`, and persist once on `ACTION_UP` / `ACTION_CANCEL` (and on double-tap reset).
- **Tablet / rotation clamping:** A ratio valid on a tall screen might be slightly tight on a short landscape screen. → *Mitigation:* Compute dynamic bounds from `containerSizePx` and `minPanePx` (`~56dp` header height) and re-clamp in `onConfigurationChanged`.
