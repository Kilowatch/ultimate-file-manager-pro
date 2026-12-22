# Implementation Plan: Android TV Image Viewer Full-Screen UX & Video Thumbnail Title Reliability

## Goals
Satisfy every success criterion in [.plans/spec.md](file:///F:/Share/UFM/.plans/spec.md):
- Full-screen edge-to-edge image viewing on Android TV with translucent overlay controls hidden by default (and system bars hidden in clean mode).
- Direct D-pad **Left / Right** flipping between sibling images in the same folder when in clean full-screen mode (and not zoomed/editing).
- Clean-screen zoom & pan on TV with no persistent magnifying-glass icon or control bar stuck on-screen.
- Consistently visible, high-contrast video thumbnail titles in TV grid views across both **below-thumbnail** and **overlay** modes, day/night resource configs, D-pad focus changes, and view recycling.
- Strict Android TV 3-state compliance (Focused yellow fill + dark text/icons, Selected/Checked unfocused accent surface + 2dp accent border + white text/icons, Unfocused frosted glass + visible outline + crisp white text/icons; Colorblind Palette aware).
- Zero regressions on mobile image viewer or mobile grid views.

## Architecture Overview
1. **Overlay Layout Pattern (matching `SlideShowActivity`):** Convert `activity_image_viewer_tv.xml` from a vertical `LinearLayout` into a `FrameLayout` where `viewPager` fills `match_parent × match_parent`, while `layoutTvHeader` floats at `top` and a new `layoutTvBottomOverlay` (wrapping the draw/text style bars and `scrollTvControlBar`) floats at `bottom`. Both overlays start `gone`.
2. **Pure-Kotlin TV Key Routing Policy (`TvImageKeyPolicy`):** Extract D-pad & Back routing decisions into a pure-Kotlin object with zero Android framework or `android.util.Log` imports so every state transition (clean/controls/zoomed/edge/edit mode) is unit-testable under plain JUnit 4.
3. **Auto-Hide Reuse:** Reuse the existing [ControlsTimeoutManager.kt](file:///F:/Share/UFM/app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ControlsTimeoutManager.kt) (`loadDurationMs(context)`) and `WindowInsetsControllerCompat` (`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`) so UFM Viewer matches `SlideShowActivity` behavior and respects the user's configured controls auto-hide duration.
4. **Zoom-Pan Edge Coordination:** Add a lightweight `canPanHorizontally(dx)` delegate to [ImageZoomGestureController.kt](file:///F:/Share/UFM/app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageZoomGestureController.kt) backed by existing `ImageZoomMath.canConsumeHorizontalPan(...)`.
5. **TV Grid Title Reliability:**
   - Fix `FileNameDisplayHelper.applyFileNameDisplay(...)` so TV grid items (`isTv && isGrid`) use safe multi-line wrapping with `scrollX = 0` and marquee disabled (instead of entering the `isTv` single-line horizontal-scroll branch before checking `isGrid`).
   - Add a dedicated dark bottom gradient scrim (`gradient_bottom_shadow_tv.xml`) and enforce explicit visible white text on TV overlay cards (`isTv && !isBelow`) so titles stay legible regardless of day/night config or thumbnail brightness.
   - Remove the asymmetric `if (isTv) return` inside `FileAdapter.applyGridTextColor(...)` and explicitly reset `txtName.visibility = View.VISIBLE` in both `FileAdapter` and `NetworkFileAdapter`.

> **Resource Flavour Sweep:** Verified all source sets under `app/src/*/res/`. No `foss/` or `tv/` overrides exist for `activity_image_viewer_tv.xml`, `item_file_grid.xml`, `item_file_grid_overlay.xml`, `gradient_bottom_shadow.xml`, or `selector_tv_card.xml` — all live solely in `app/src/main/res/`.

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TvImageKeyPolicy.kt` — Pure-Kotlin TV key & Back decision logic
- **What:** Encapsulates D-pad Left/Right/Up/Down/Center/Menu and Back key decisions for TV image viewing.
- **Key details:** Zero Android imports (no `android.util.Log`). Exposes:
  - `enum class TvViewMode { NORMAL, ZOOM, PAN }`
  - `enum class TvKeyAction { PASS_TO_SUPER, SHOW_CONTROLS, HIDE_CONTROLS, ENTER_PAN_MODE, ENTER_ZOOM_MODE, NAV_PREV, NAV_NEXT, PAN_LEFT, PAN_RIGHT, PAN_UP, PAN_DOWN, ZOOM_IN, ZOOM_OUT, RESET_AND_EXIT_ZOOM, HANDLE_EDIT_BACK, FINISH }`
  - `fun resolveKeyAction(key: TvKey, viewMode: TvViewMode, controlsVisible: Boolean, isEditMode: Boolean): TvKeyAction`
  - `fun resolveBackAction(viewMode: TvViewMode, controlsVisible: Boolean, isEditMode: Boolean): TvKeyAction`
  - Precedence rules:
    - When `isEditMode == true`: all D-pad keys return `PASS_TO_SUPER` (controls stay visible, no accidental page flip); Back returns `HANDLE_EDIT_BACK`.
    - When `controlsVisible == true`: D-pad keys return `PASS_TO_SUPER` (caller resets auto-hide timer); Back returns `HIDE_CONTROLS`.
    - When `controlsVisible == false` and `!isEditMode`:
      - `viewMode == NORMAL`: `LEFT` → `NAV_PREV`, `RIGHT` → `NAV_NEXT`, `CENTER`/`ENTER`/`MENU` → `SHOW_CONTROLS`, `UP`/`DOWN` → `PASS_TO_SUPER`, `BACK` → `FINISH`.
      - `viewMode == ZOOM`: `UP` → `ZOOM_IN`, `DOWN` → `ZOOM_OUT`, `CENTER`/`ENTER` → `ENTER_PAN_MODE`, `MENU` → `SHOW_CONTROLS`, `LEFT`/`RIGHT` → `PASS_TO_SUPER` (consumed, no flip), `BACK` → `RESET_AND_EXIT_ZOOM`.
      - `viewMode == PAN`: `LEFT` → `PAN_LEFT`, `RIGHT` → `PAN_RIGHT`, `UP` → `PAN_UP`, `DOWN` → `PAN_DOWN`, `CENTER`/`ENTER` → `ENTER_ZOOM_MODE`, `MENU` → `SHOW_CONTROLS`, `BACK` → `ENTER_ZOOM_MODE`.

### `app/src/main/res/drawable/gradient_bottom_shadow_tv.xml` — Always-dark scrim for TV grid overlay titles
- **What:** Rectangle gradient from `#E6000000` (bottom, `angle="90"`) to `@android:color/transparent` (top).
- **Key details:** Guarantees high-contrast readability behind `#FFFFFFFF` video titles on TV even if day theme resources are active.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/TvImageKeyPolicyTest.kt` — Plain JUnit 4 unit tests
- **What:** Tests every state branch in `TvImageKeyPolicy` (clean+fit, clean+zoomed center, clean+zoomed at left/right edges, controls visible, edit mode active, Back precedence ladder).

## Files to Modify

### `app/src/main/res/layout/activity_image_viewer_tv.xml` — Full-screen FrameLayout with overlay header & bottom controls
- **What:** Replace vertical `LinearLayout` root with `FrameLayout` matching `activity_slideshow_tv.xml`.
- **Key details:**
  - `viewPager`: `match_parent × match_parent`, `android:focusable="false"`.
  - `layoutTvHeader`: `android:layout_gravity="top"`, `android:visibility="gone"`, translucent `#99000000`, `elevation="4dp"`, keeping existing `selector_tv_media_btn` + `@color/tv_button_text_selector` 3-state styling.
  - New `LinearLayout` (`@+id/layoutTvBottomOverlay`): `android:layout_gravity="bottom"`, vertical, `android:visibility="gone"`, `elevation="4dp"`, containing:
    - `@layout/layout_draw_style_bar_tv`
    - `@layout/layout_text_style_bar_tv`
    - `HorizontalScrollView` (`@+id/scrollTvControlBar`, `background="#CC000000"`) wrapping `tvControlBar`.
  - All existing button IDs remain unchanged so Kotlin bindings stay clean.
  - Audit every button in `layoutTvHeader` and `tvControlBar` to confirm 3-state drawable + `@color/tv_button_text_selector` (no static dark/grey unfocused text).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageZoomGestureController.kt` — Expose horizontal edge check
- **What:** Add `fun canPanHorizontally(dx: Float): Boolean` delegating to `ImageZoomMath.canConsumeHorizontalPan(transform, dx, imageView.width.toFloat(), imageWidth, imageHeight)`.
- **Key details:** Read-only, no side effects, keeps all edge math inside `ImageZoomMath`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt` — Clean mode, auto-hide, D-pad flipping & clean zoom/pan
- **What:** Wire `TvImageKeyPolicy`, overlay visibility toggle, auto-hide timer, system bar hiding, sibling flipping, and zoom reset on TV.
- **Key details:**
  - Add fields: `controlsVisible`, `layoutTvHeader: View?`, `layoutTvBottomOverlay: View?`, `tvHandler = Handler(Looper.getMainLooper())`, `hideControlsRunnable = Runnable { hideControls() }`.
  - In `setupTvControls()`:
    - Call `showControls()` and `resetHideTimer()` on open so the header and controls appear briefly and auto-hide into clean full-screen mode after `ControlsTimeoutManager.loadDurationMs(this)`.
    - Clicking the **Zoom** icon (`btnZoomIn`) hides all controls immediately (`hideControls()`), sets `tvViewMode = TvViewMode.ZOOM`, optionally applies an initial zoom step if currently at default fit, and shows the transient auto-fading hint pill `@string/tv_zoom_mode_hint`.
    - Pressing **OK/Center** toggles cleanly between `TvViewMode.ZOOM` (Up/Down zoom, showing `@string/tv_zoom_mode_hint`) and `TvViewMode.PAN` (4-way clamped D-pad pan, showing `@string/tv_pan_mode_hint`) with zero persistent icons.
    - Wrap all other control button click listeners to call `resetHideTimer()`.
    - Ensure `btnEditMode`, `btnDrawToggle`, `btnCropToggle`, `btnTextToggle` keep controls visible and cancel the auto-hide timer while `editState.isEditMode` is true.
  - Add `showControls()`, `hideControls()`, `resetHideTimer()` (using `ControlsTimeoutManager.loadDurationMs(this)`), `navigatePrev()`, `navigateNext()`.
  - Override `onKeyDown(keyCode: Int, event: KeyEvent?): Boolean` (TV only):
    - Map Android `KeyEvent` codes to `TvImageKeyPolicy.TvKey`.
    - Dispatch `TvKeyAction` using `panStep = 80f`, `zoomIn = 1.25f`.
    - When `controlsVisible == true`, call `resetHideTimer()` on any D-pad key press.
  - Update `handleBackRequest()`:
    - On TV when `!editState.isEditMode`, consult `TvImageKeyPolicy.resolveBackAction(controlsVisible, false, isZoomedIn)`: dismiss controls first, then reset zoom, then finish.
  - In `updateHeaderForPosition(position)`:
    - When moving to a new page, reset the previous/active holder's zoom controller to fit so zoom never carries over unexpectedly.
  - In `exitEditMode()`:
    - Restart `resetHideTimer()` so controls auto-hide again once editing finishes.
  - In `onPause()` and `onDestroy()`: remove `hideControlsRunnable` callbacks.
  - Guard `layoutTvHeader` / `layoutTvBottomOverlay` padding in `WindowInsetsCompat` listener so overlays remain nicely inset when shown without shifting the full-screen `viewPager`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FileNameDisplayHelper.kt` — Safe wrapping for TV grid items
- **What:** Handle `isTv && isGrid` before the general `isTv` branch inside `applyFileNameDisplay(...)`.
- **Key details:**
  - When `isTv && isGrid`: cancel any active marquee (`ScrollingTextHelper.cancelScrolling(textView)`), set `setHorizontallyScrolling(false)`, reset `scrollX = 0`, apply `maxLines` (`1` for truncate/truncate-middle, `3` for multiline-3/unlimited, `2` default), `TextUtils.TruncateAt.MIDDLE` or `END`, `BREAK_STRATEGY_SIMPLE`, and `formatForWrapping(displayName)`.
  - Preserves existing behavior for TV **list** items (`isTv && !isGrid`) and all mobile views.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt` — TV grid title visibility, scrim & color consistency
- **What:** Fix TV grid title binding and focus/blur updates for both below-thumbnail and overlay modes.
- **Key details:**
  - During bind for `isGrid`: explicitly set `txtName.visibility = View.VISIBLE` and reset `txtName.alpha = 1f`.
  - In `applyGridTextColor(file)`: remove early `if (isTv) return` so TV grid items properly refresh their title color on blur/recycle.
  - In `updateTextColorForDrawable(...)`: when `isTv && isGrid && !GridTextPositionPreferenceManager.isBelow(context)`, use `android.graphics.Color.WHITE` and ensure `txtName.setBackgroundResource(R.drawable.gradient_bottom_shadow_tv)`; when `isTv && isGrid && isBelow`, use `R.color.tv_text_primary` (or high-contrast color matching card background — verify day/night TV card surface during implementation).
  - Ensure `txtName` retains readable color when focused and unfocused in TV grid mode (and does not leak clipboard colors after recycling).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkFileAdapter.kt` — Mirror TV grid title fix for network/cloud browsers
- **What:** Apply the same TV grid title visibility, scrim, and color consistency rules as `FileAdapter.kt`.
- **Key details:**
  - Explicitly set `txtName.visibility = View.VISIBLE` and `txtName.alpha = 1f` for grid items.
  - In `updateTextColorForDrawable(...)`: use white text + `gradient_bottom_shadow_tv` in TV overlay mode (`isTv && isGrid && !isBelow`).
  - Keep `FileNameDisplayHelper.applyFileNameDisplay(...)` consistent with `FileAdapter.kt`.

### `app/src/main/res/layout/item_file_grid_overlay.xml` — Ensure title renders above thumbnail frame
- **What:** Add `android:elevation="2dp"` (or ensure stacking order places `txtFileName` above `frameIcon` and badges without clipping).
- **Key details:** Keeps existing mobile appearance unchanged while preventing any child surface from drawing over `txtFileName`.

## Data Model
No database, schema, or SharedPreferences changes required. Reuses `ControlsTimeoutManager` and `GridTextPositionPreferenceManager` as-is.

## Dependencies
None — no new third-party dependencies.

## Test Plan
### Automated
1. Run plain JUnit 4 unit tests:
   `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.TvImageKeyPolicyTest"`
   - Covers: clean+fit Left/Right → `NAV_PREV`/`NAV_NEXT`; clean+fit Up → `ZOOM_IN`; clean+fit Center/Enter/Menu → `SHOW_CONTROLS`; clean+zoomed panning vs edge flip; controls visible → `PASS_TO_SUPER`; edit mode → `PASS_TO_SUPER` and `HANDLE_EDIT_BACK`; Back ladder (`HIDE_CONTROLS` → `RESET_ZOOM` → `FINISH`).
2. Compile check:
   `./gradlew assembleMobileGoogleDebug`

### Manual Verification (Android TV / Onn 4K Pro)
1. **Clean full-screen entry:** Open an image in UFM Viewer on TV → image fills the entire screen edge-to-edge with header, bottom icon bar, and system bars hidden.
2. **Overlay toggle & auto-hide:** Press `OK/Center` → header + bottom controls appear with focus; wait for configured timeout → controls auto-hide back to clean mode. Press `Back` while controls visible → hides controls without exiting.
3. **D-pad Left/Right flipping:** In clean mode at default fit, press Right/Left repeatedly → flips directly through sibling images; header title/info stays synced when revealed; single-image folder does not crash.
4. **Clean-screen zoom & pan:** In clean mode, press `Up` → zooms in with zero magnifying-glass icons on-screen. Use `Left/Right/Up/Down` to pan; hitting left/right edge flips cleanly (or stays clamped). Press `Back` → returns to fit; press `Back` again → exits. Also zoom via controls, wait for auto-hide → zoom persists cleanly without icons.
5. **Edit mode safety:** Show controls → enter Edit mode → confirm controls do NOT auto-hide and `Left/Right` does NOT accidentally switch images.
6. **TV 3-state compliance:** Inspect every button in `layoutTvHeader` and `tvControlBar` — yellow fill + dark icon/text when focused, accent surface + 2dp accent border when active/selected (unfocused), frosted glass + visible border + crisp white icon/text when unfocused.
7. **Video thumbnail titles (TV grid):** Test Local and Network folders with many videos in both **Below** and **Overlay** grid modes, including very long filenames, bright/dark thumbnails, corrupt/placeholder thumbnails, fast scrolling/recycling, and D-pad focus changes → every video title remains visible and readable.
8. **Mobile regression check:** Confirm pinch-zoom, double-tap, horizontal swipe, edit tools, and mobile grid views remain unchanged.

## Risks & Mitigations
- **Risk:** `onKeyDown` intercepts Left/Right while focus is on a button inside an open overlay.
  - **Mitigation:** `TvImageKeyPolicy` returns `PASS_TO_SUPER` whenever `controlsVisible == true` or `isEditMode == true`.
- **Risk:** Auto-hide timer hides controls while the user is editing an image.
  - **Mitigation:** `resetHideTimer()` is a no-op and `hideControls()` returns early whenever `editState.isEditMode` is true; callbacks are removed in `onPause()`/`onDestroy()`.
- **Risk:** `ViewPager2` recycles or reuses zoomed `ImageView` transform when flipping images.
  - **Mitigation:** Call `zoomController?.reset()` inside `updateHeaderForPosition(...)` when switching pages.
- **Risk:** `item_file_grid.xml` below-thumbnail text uses `tv_text_primary` which resolves dark `#FF111827` in day `values/colors.xml` if a TV theme triggers day mode.
  - **Mitigation:** During implementation verify the resolved `cardBackgroundColor` on TV grid cards and ensure text color matches card luminance explicitly (never dark text on dark glass).
- **Risk:** Changing `FileAdapter` / `NetworkFileAdapter` affects mobile grid styling.
  - **Mitigation:** Gate all new scrim and white-text overrides strictly behind `isTv`.
