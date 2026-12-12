# Implementation Plan: Variable Hold-to-Speed Scrubbing in UFM Media Player

## Goals
Implement variable hold-to-speed scrubbing (starting at the user's configured Hold Speed Multiplier, default `2.0x`, and stepping in `0.25x` increments up to `4.0x`) across both the full-screen UFM Media Player and the Twin Window player pane on mobile touchscreens, with a professional frosted-glass HUD, horizontal stepped speed ruler, haptic feedback on each step, and clean restoration to normal/pre-hold speed on release or interruption.

Satisfies all requirements and success criteria in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md).

## Architecture Overview
1. **Pure-Kotlin Speed Scrubbing Math (`PlaybackControlMath` in `VideoPlaybackEngine.kt`):**
   - Add pure-Kotlin, JUnit-testable functions for generating `0.25x` speed steps from `baseSpeed` to `4.0x`, mapping horizontal drag `deltaX` (with ~30dp per step and adaptive compression when starting near the right edge) to discrete steps clamped to `[baseSpeed, 4.0x]`, and formatting multipliers cleanly (`2x`, `2.25x`, `2.5x`, `4x`).
2. **Gesture State Machine (`PlayerGestureController.kt`):**
   - Extend `HOLD_SPEED` in `PlayerGestureController` to record the long-press anchor `X`, track `ACTION_MOVE` while `isHoldSpeedActive` is true, compute the active speed step, trigger haptic feedback (`HapticFeedbackConstants.CLOCK_TICK`) on step changes, notify the host via `onHoldSpeedChanged(Float)`, and expose `cancelHoldSpeed()` for lifecycle interruptions (`onPause`).
   - Enforce activation only when video is actively playing (`isActuallyPlaying`), gestures are enabled, screen is unlocked, and video is unzoomed.
3. **Professional Frosted-Glass HUD & Stepped Ruler (`HoldSpeedRulerView.kt` + `PlayerGestureOverlayView.kt` + `view_player_gesture_overlay.xml`):**
   - Create a custom `HoldSpeedRulerView` that renders a sleek horizontal stepped ruler with `0.25x` tick marks, amber-gold (`#FBBF24`) progress fill, glowing active thumb indicator, smooth animated transitions, and compact endpoint labels (`2x`..`4x`).
   - Upgrade `holdSpeedPill` in `view_player_gesture_overlay.xml` to house the speed badge (`txtHoldSpeed`), a subtle directional hint (`txtHoldSpeedHint`), and `HoldSpeedRulerView`, supporting compact sizing for Twin Window panes.
4. **Dual Host Integration (`UFMPlayerActivity.kt` & `TwinWindowPlayerFragment.kt`):**
   - Wire `onHoldSpeedChanged`, `getHoldSpeedBase`, `isActuallyPlaying`, and `onPause()` cancellation in `UFMPlayerActivity.kt`.
   - Add `PlayerGestureOverlayView` to `fragment_twin_player.xml` and wire `PlayerGestureController` in `TwinWindowPlayerFragment.kt` (replacing the old `speedDetector` long-press-for-sheet behavior while keeping the controls speed button intact).

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/HoldSpeedRulerView.kt`
- **What:** Custom `View` rendering the horizontal stepped speed ruler (`baseSpeed` to `4.0x` in `0.25x` increments) inside `holdSpeedPill`.
- **Key details:**
  - `fun configure(baseSpeed: Float, maxSpeed: Float = 4.0f, step: Float = 0.25f)` — sets the discrete steps and resets visual position.
  - `fun setSelectedSpeed(speed: Float, animate: Boolean = true)` — smoothly animates an internal fraction (`0f..1f`) via `ValueAnimator` (`110ms`, `DecelerateInterpolator`) and invalidates.
  - `onDraw(canvas)` — draws rounded frosted track (`#33FFFFFF`), `#FBBF24` active fill, crisp tick marks at each `0.25x` step, highlighted active thumb circle with subtle glow, and compact `2x` / `3x` / `4x` labels below/beside the track.
  - Adapts padding/width cleanly for both full-screen and Twin Window compact mode.

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/VideoPlaybackEngine.kt`
- **What:** Extend `PlaybackControlMath` (around lines 129–152) with pure-Kotlin hold-speed scrubbing helpers.
- **Key details:**
  - `const val HOLD_SPEED_STEP = 0.25f`
  - `const val HOLD_SPEED_MAX = 4.0f`
  - `fun buildHoldSpeedSteps(baseSpeed: Float, maxSpeed: Float = HOLD_SPEED_MAX, step: Float = HOLD_SPEED_STEP): List<Float>`
  - `fun computeHoldSpeedForDrag(baseSpeed: Float, deltaX: Float, stepDistancePx: Float, availableRightPx: Float, maxSpeed: Float = HOLD_SPEED_MAX, step: Float = HOLD_SPEED_STEP): Float` — clamps `deltaX >= 0f`, compresses `effectiveStepPx` if `availableRightPx < (steps.size - 1) * stepDistancePx` (with a sensible minimum floor so it never divides by zero or jumps erratically), and returns the exact step.
  - `fun formatHoldSpeed(multiplier: Float): String` — formats `2.0f -> "2x"`, `2.25f -> "2.25x"`, `2.5f -> "2.5x"`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/PlayerGestureController.kt`
- **What:** Add horizontal speed-scrubbing state, `ACTION_MOVE` tracking during `HOLD_SPEED`, haptic ticks, `isActuallyPlaying` gate, and `cancelHoldSpeed()`.
- **Key details:**
  - Add constructor parameters with safe defaults:
    - `private val isActuallyPlaying: () -> Boolean = { true }`
    - `private val getHoldSpeedBase: () -> Float = { 2.0f }`
    - `private val onHoldSpeedChanged: (Float) -> Unit = {}`
  - Track `holdSpeedAnchorX`, `holdSpeedBase`, `holdSpeedCurrent`, and `holdSpeedStepPx` (`30dp` converted via `TypedValue.applyDimension`).
  - In `onLongPress(e)` (L142–152): require `canHandleGestures() && isActuallyPlaying() && currentZoom <= 1.05f && currentGesture == GestureType.NONE`; initialize anchor & base speed, trigger initial haptic feedback, and call `onHoldSpeedStart()`.
  - In `handleTouchEvent(event)` (L229–230): when `isHoldSpeedActive` and `event.actionMasked == MotionEvent.ACTION_MOVE`, compute `deltaX = event.x - holdSpeedAnchorX` and `availableRightPx`, call `PlaybackControlMath.computeHoldSpeedForDrag(...)`, and if the step changed, update `holdSpeedCurrent`, perform `HapticFeedbackConstants.CLOCK_TICK`, and invoke `onHoldSpeedChanged(newSpeed)`. Keep returning `true` so seek/brightness/volume/pan never fire mid-hold.
  - Add `fun cancelHoldSpeed()` to cleanly reset `isHoldSpeedActive`, `currentGesture = GestureType.NONE`, and invoke `onHoldSpeedEnd()`.

### `app/src/main/res/layout/view_player_gesture_overlay.xml`
- **What:** Upgrade `holdSpeedPill` (L215–237) from a single `TextView` into a polished frosted-glass HUD card with speed badge, directional hint, and `HoldSpeedRulerView`.
- **Key details:**
  - `holdSpeedPill` (`LinearLayout`, `orientation="vertical"`, `bg_player_gesture_hud`, `elevation="10dp"`, `layout_gravity="top|center_horizontal"`, `layout_marginTop="24dp"`).
  - Top row (`LinearLayout`, `horizontal`, `gravity="center_vertical"`): `txtHoldSpeed` (`15sp` bold `#FBBF24`) + `txtHoldSpeedHint` (`11sp` `#B3FFFFFF`, `@string/player_hold_speed_hint`).
  - Bottom row: `<za.kilowatch.ultimatefilemanager.viewer.HoldSpeedRulerView android:id="@+id/holdSpeedRuler" ... />`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/PlayerGestureOverlayView.kt`
- **What:** Bind `txtHoldSpeedHint` and `holdSpeedRuler`, update `showHoldSpeed(...)`, add `updateHoldSpeed(...)` and `setCompactMode(compact: Boolean)`.
- **Key details:**
  - `fun showHoldSpeed(multiplier: Float, baseSpeed: Float = multiplier)` — configures `holdSpeedRuler`, sets `txtHoldSpeed` using `PlaybackControlMath.formatHoldSpeed(multiplier) + " >>"`, shows hint when `multiplier < 4.0f`, and calls `fadeIn(holdSpeedPill)`.
  - `fun updateHoldSpeed(multiplier: Float)` — updates `txtHoldSpeed`, animates `holdSpeedRuler.setSelectedSpeed(multiplier, animate = true)`, and hides/dims `txtHoldSpeedHint` once the user starts scrubbing past `baseSpeed`.
  - `fun setCompactMode(compact: Boolean)` — scales top margin and ruler width for Twin Window panes.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt`
- **What:** Wire variable hold-speed callbacks and lifecycle cleanup in `UFMPlayerActivity` (around L1601–1665 and `onPause()` L1272).
- **Key details:**
  - Pass `isActuallyPlaying = { isCurrentPlaybackPlaying() }`, `getHoldSpeedBase = { PlayerPreferencesManager.getHoldSpeedMultiplier(this) }`, `onHoldSpeedStart = { ... overlay.showHoldSpeed(boost, boost) }`, and `onHoldSpeedChanged = { speed -> applyEffectiveSpeed(speed); overlay.updateHoldSpeed(speed) }`.
  - In `onPause()`, call `gestureController?.cancelHoldSpeed()` so backgrounding/switching apps never leaves playback stuck at boosted speed.

### `app/src/main/res/layout/fragment_twin_player.xml`
- **What:** Add `PlayerGestureOverlayView` (`@+id/gestureOverlay`) above the video surface and below `topBar`/`controlsLayout` (leaving `fragment_twin_player_tv.xml` untouched).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TwinWindowPlayerFragment.kt`
- **What:** Replace the local `speedDetector` long-press-to-sheet handler (L206–217) with `PlayerGestureController` + `PlayerGestureOverlayView` (in compact mode).
- **Key details:**
  - Bind `gestureOverlay = view.findViewById(R.id.gestureOverlay)` and call `gestureOverlay.setCompactMode(true)`.
  - Instantiate `PlayerGestureController` with `isGesturesEnabled = { PlayerPreferencesManager.isGesturesEnabled(requireContext()) }`, `isVideoPlaying = { !isAudioOnly }`, `isActuallyPlaying = { player?.isPlaying == true }`, `getHoldSpeedBase = { PlayerPreferencesManager.getHoldSpeedMultiplier(requireContext()) }`, `onHoldSpeedStart`, `onHoldSpeedChanged`, `onHoldSpeedEnd`, and `onSingleTap = { toggleControls() }` (keeping controls speed button opening `showSpeedSheet()`).
  - In `onPause()`, call `gestureController?.cancelHoldSpeed()`.

### `app/src/main/res/values/strings.xml`
- **What:** Add `player_hold_speed_hint` (`"Slide right for faster"`). (New string only; no existing strings modified.)

## Data Model
No persistent data model or SharedPreferences changes required; reuses `PlayerPreferencesManager.getHoldSpeedMultiplier(context)` (default `2.0f`) and `PlayerPreferencesManager.isGesturesEnabled(context)`.

## Dependencies
None. Uses existing Android SDK (`ValueAnimator`, `Canvas`, `HapticFeedbackConstants`, `TypedValue`) and existing `PlaybackControlMath`.

## Test Plan
- **Unit Tests (`MpvRxPlayerUnitTests.kt`):**
  - Test `PlaybackControlMath.buildHoldSpeedSteps`: default `2.0f` produces `[2.0, 2.25, 2.5, 2.75, 3.0, 3.25, 3.5, 3.75, 4.0]`; custom `1.5f` and `2.5f` bases produce expected `0.25x` steps; `4.0f` produces `[4.0]`.
  - Test `PlaybackControlMath.computeHoldSpeedForDrag`: `deltaX <= 0` returns `baseSpeed`; `deltaX` at step boundaries increments by `0.25x`; dragging past max clamps at `4.0f`; dragging back left steps down cleanly; right-edge compression (`availableRightPx` small) still reaches `4.0f`.
  - Test `PlaybackControlMath.formatHoldSpeed`: `2.0f -> "2x"`, `2.25f -> "2.25x"`, `2.5f -> "2.5x"`, `4.0f -> "4x"`.
- **Build & Verification:**
  - Run `./gradlew testGoogleDebugUnitTest` (or relevant unit test task) and `./gradlew assembleGoogleDebug` to verify compilation and tests.
  - Verify on-device/emulator: long-press starts at `2x`, swipe right steps `2.25x`..`4x` with haptic ticks and ruler animation, swipe left steps back down to `2x`, release restores `1x`, works in both `UFMPlayerActivity` and `TwinWindowPlayerFragment`, paused video ignores hold-speed, and `onPause()` cancels cleanly.

## Risks & Mitigations
- **Touch starts near right edge:** Adaptive step compression when `availableRightPx < totalNominalDragPx` ensures `4.0x` is always reachable without running off-screen.
- **Twin Window pane width is narrower than full-screen:** `setCompactMode(true)` scales `HoldSpeedRulerView` width/padding so the frosted HUD never clips inside a Twin Window pane.
- **Lifecycle interruption mid-hold (call/home/background):** Calling `gestureController?.cancelHoldSpeed()` in `onPause()` in both `UFMPlayerActivity` and `TwinWindowPlayerFragment` guarantees speed is restored and HUD is dismissed.
- **No `foss`/`tv` resource overrides:** Verified neither `app/src/foss/res` nor `app/src/tv/res` overrides `view_player_gesture_overlay.xml` or `bg_player_gesture_hud.xml`; `fragment_twin_player_tv.xml` is left untouched.
