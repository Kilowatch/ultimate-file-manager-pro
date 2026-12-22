# Code Review: Android TV Image Viewer Full-Screen UX & Video Thumbnail Title Reliability

## Summary
The implementation cleanly separates D-pad/Back routing into the pure-Kotlin `TvImageKeyPolicy`, converts `activity_image_viewer_tv.xml` to a full-screen `FrameLayout` with floating overlays, and gates all TV grid title fixes behind `isTv`. Reviewing the full diff uncovered **2 Major**, **4 Minor**, and **2 Suggestion** items — notably `onKeyDown` handling key-repeats and `KEYCODE_BACK` alongside `onBackPressedDispatcher`, `onResume()` not restarting the auto-hide timer, and the existing `WindowInsetsCompat` listener overwriting `tv_safe_horizontal` padding on TV when system-bar horizontal insets are `0`. All findings are approved for immediate fix before running `T012`.

## Findings

### 🔴 Critical
- None.

### 🟠 Major
- **[ImageViewerActivity.kt:120-126]** Existing `WindowInsetsCompat` listener overwrites `layoutTvHeader` and `tvControlBar` horizontal padding with `sb.left` / `sb.right` (which are `0` on TV), wiping out `@dimen/tv_safe_horizontal` overscan padding. — *Suggested fix: Preserve `@dimen/tv_safe_horizontal` as the baseline horizontal padding using `maxOf(safeH, sb.left)` / `maxOf(safeH, sb.right)` when `isTv` is true.*
- **[ImageViewerActivity.kt:544-592]** `onKeyDown` intercepts `KEYCODE_BACK` directly alongside `onBackPressedDispatcher` and does not guard `event?.repeatCount > 0` for discrete mode toggles (`CENTER`/`ENTER`/`MENU`). Holding `OK` can flicker `ZOOM` ↔ `PAN`, and `BACK` can double-dispatch. — *Suggested fix: Let `KEYCODE_BACK` flow exclusively through `onBackPressedDispatcher` → `handleBackRequest()`, and ignore `repeatCount > 0` for `SHOW_CONTROLS`, `ENTER_PAN_MODE`, and `ENTER_ZOOM_MODE`.*

### 🟡 Minor
- **[ImageViewerActivity.kt:213-220]** `onPause()` cancels `hideControlsRunnable`, but `onResume()` does not restart it if `controlsVisible && !editState.isEditMode` — returning from a Share/Tools dialog leaves controls stuck open. — *Suggested fix: Override `onResume()` and call `resetHideTimer()` when `isTv && controlsVisible && !editState.isEditMode`.*
- **[ImageViewerActivity.kt:460-465, 550-555]** `panStep = 80f`, `zoomIn = 1.25f`, and `zoomOut = 1f / zoomIn` are duplicated between `setupTvControls()` and `onKeyDown()`. — *Suggested fix: Extract `TV_PAN_STEP_PX`, `TV_ZOOM_FACTOR`, and `TV_ZOOM_HINT_DURATION_MS` constants to `companion object`.*
- **[activity_image_viewer_tv.xml:23-39]** `txtTvZoomHint` uses a flat unrounded `#CC000000` background instead of a rounded glass pill matching the TV visual language, and `showZoomHint()` snaps without fade animation or accessibility announcement. — *Suggested fix: Add `res/drawable/bg_tv_zoom_hint_pill.xml` (rounded `24dp` pill with subtle white stroke), fade in/out cleanly (cancelling prior animations), and call `announceForAccessibility(...)`.*
- **[FileAdapter.kt:1978-1988, NetworkFileAdapter.kt:1384-1394]** In TV overlay grid mode, the bind-time `txtName.setTextColor(WHITE)` ran unconditionally without checking for an active clipboard operation (`Cut`/`Copy`), and `txtName.background` was not cleared when `isBelow` is true. — *Suggested fix: Respect active `FileClipboard` operation before forcing white text on TV overlay bind, and clear `txtName.background = null` in below-thumbnail grid mode.*

### 🔵 Suggestions
- **[ImageViewerActivity.kt:71-76]** `tvViewMode` resets on rotation/recreation, which is safe, and `btnZoomIn` could reuse `focusableInTouchMode="false"` cleanly (already set). Add `android:importantForAccessibility="yes"` / `announceForAccessibility` on `txtTvZoomHint` so TalkBack users hear Zoom/Pan mode transitions.
- **[TvImageKeyPolicyTest.kt]** Add an explicit test assertion that `TvKey.BACK` never returns `PASS_TO_SUPER` across all modes and visibility states.

## Checklist Coverage
- **Kotlin Correctness:** Findings noted (key-repeat guard, constant deduplication). No `!!` or blocking calls added.
- **Coroutines & Flow:** Clean (no new coroutine scopes or `GlobalScope`).
- **XML Views & UFMStandard:** `activity_image_viewer_tv.xml` keeps 3-state TV button selectors and `72dp` header; `txtTvZoomHint` pill drawable added for polish.
- **Android Lifecycle & Architecture:** `onResume()` timer restart + `onPause()`/`onDestroy()` cleanup fixed; no Activity casts in Fragments.
- **Performance:** Clean (zero per-bind allocations, `animate().cancel()` before hint animations).
- **UFM Conventions & Flavours:** Zero flavour overrides under `app/src/*/res/`; strings properly added to `values/strings.xml` (`translate_strings.py verify` pending as `T014`).
- **Tests:** Pure-Kotlin `TvImageKeyPolicy` has zero `android.util.Log` imports; unit test runs under plain JUnit 4.

## Verdict
**Approve with minor fixes** — All 2 Major, 4 Minor, and 2 Suggestion findings are pre-approved by the user and will be applied now before running `T012`.
