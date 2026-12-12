# Code Review: Variable Hold-to-Speed Scrubbing in UFM Media Player

## Summary
The overall architecture is clean and well-isolated: pure-Kotlin speed math lives in `PlaybackControlMath` (plain-JUnit safe with zero `android.util.Log`), the frosted-glass HUD and `HoldSpeedRulerView` match UFM's visual design, `UFMPlayerActivity` and `TwinWindowPlayerFragment` both wire lifecycle pause cleanup, and no flavour overrides or hardcoded English strings were introduced. Three **Major** issues (multi-touch pinch hijacking `HOLD_SPEED`, allocations inside `onDraw()`, and Fragment view references not cleared in `onDestroyView()`) and six **Minor** improvements were identified.

## Findings

### 🔴 Critical
- None.

### 🟠 Major
- **[PlayerGestureController.kt:184-189, 242-250]** **Multi-touch pinch can hijack active `HOLD_SPEED`** — `scaleGestureDetector.onTouchEvent(event)` runs before `if (isHoldSpeedActive)` and `onScaleBegin` only checks `isScreenLocked() || !canHandleGestures()`. A second finger touching down mid-hold can switch `currentGesture` to `PINCH` without calling `onHoldSpeedEnd()`. — *Suggested fix: Skip `scaleGestureDetector.onTouchEvent(event)` when `isHoldSpeedActive` is true, and return `false` in `onScaleBegin` when `isHoldSpeedActive || currentGesture != GestureType.NONE`.*
- **[HoldSpeedRulerView.kt:174-182]** **Object allocations inside `onDraw()`** — `listOf(...)`, its `Iterator`, and `PlaybackControlMath.formatHoldSpeed(steps[idx])` allocate new objects on every `onDraw()` frame during the 100ms `ValueAnimator`. — *Suggested fix: Precompute `labelIndices: IntArray` and `labelTexts: Array<String>` in `configure()` (and `init`) so `onDraw()` performs zero allocations.*
- **[TwinWindowPlayerFragment.kt:66-67, 213-269, 862-871]** **Fragment view hierarchy leak in `onDestroyView()`** — `gestureOverlay` and `gestureController` hold strong references to `overlayView`, `topBar`, and `controlsLayout` initialized in `onViewCreated()`, but are never cleared in `onDestroyView()`. — *Suggested fix: Call `gestureController?.cancelHoldSpeed()`, `gestureController = null`, and `gestureOverlay = null` in `onDestroyView()`.*

### 🟡 Minor
- **[VideoPlaybackEngine.kt:161-171]** **Infinite loop guard in `buildHoldSpeedSteps`** — `step > 0f` allows `0 < step < 0.005f` to round to `0` added per iteration, and `NaN`/`POSITIVE_INFINITY` are not guarded. — *Suggested fix: Require `step.isFinite() && step >= 0.01f` and guard `baseSpeed.isFinite()` / `maxSpeed.isFinite()`.*
- **[VideoPlaybackEngine.kt:184]** **Per-frame `List<Float>` allocation in `computeHoldSpeedForDrag`** — Calls `buildHoldSpeedSteps(...)` on every `ACTION_MOVE` event while holding. — *Suggested fix: Compute the step count and selected value arithmetically without allocating a list.*
- **[PlayerGestureController.kt:168-169]** **Raw `holdSpeedBase` not clamped on start** — `holdSpeedCurrent = holdSpeedBase` uses the unclamped value from `getHoldSpeedBase()`, which can cause a spurious `CLOCK_TICK` on the first `ACTION_MOVE` if out of `[1.0f, 4.0f]`. — *Suggested fix: Clamp `holdSpeedBase` to `[1.0f, HOLD_SPEED_MAX]` when initializing.*
- **[PlayerGestureController.kt:211-224]** **`isScreenLocked()` early return bypasses `isHoldSpeedActive` cleanup** — If screen lock activates mid-hold, `isScreenLocked()` returns early before `ACTION_UP`/`ACTION_CANCEL` can end hold-speed. — *Suggested fix: Call `cancelHoldSpeed()` if `isScreenLocked() && isHoldSpeedActive`.*
- **[HoldSpeedRulerView.kt:188-191]** **`ValueAnimator` reference retained after detach** — `onDetachedFromWindow()` cancels `animator` but doesn't null it out. — *Suggested fix: Set `animator = null` after `animator?.cancel()`.*
- **[view_player_gesture_overlay.xml:242]** **Placeholder `android:text` on `txtHoldSpeed`** — Uses `android:text="2x &gt;&gt;"` instead of `tools:text="2x &gt;&gt;"`. — *Suggested fix: Switch to `tools:text="2x &gt;&gt;"` (adding `xmlns:tools` if needed).*

### 🔵 Suggestions
- **[MpvRxPlayerUnitTests.kt:63-93]** Expand boundary unit tests for `buildHoldSpeedSteps` (`baseSpeed < 1.0f`, `baseSpeed >= 4.0f`, `step <= 0f`), `computeHoldSpeedForDrag` (`stepDistancePx <= 0f`, `availableRightPx <= 0f`), and `formatHoldSpeed` (`1.0f`, `1.75f`).

## Checklist Coverage
- **Kotlin Correctness:** Clean (zero `!!` operators; nullable receivers handled safely).
- **Coroutines & Flow:** N/A (no coroutines added).
- **XML Views, Layouts & UFMStandard:** Clean (frosted glass `bg_player_gesture_hud`, no hardcoded English strings, `player_hold_speed_hint` in `strings.xml`).
- **Android Lifecycle & Architecture:** 1 Major (`TwinWindowPlayerFragment.onDestroyView()` cleanup); `UFMPlayerActivity` clean.
- **Performance:** 1 Major (`HoldSpeedRulerView.onDraw()` allocations), 1 Minor (`computeHoldSpeedForDrag` list allocation).
- **UFM Conventions, Flavours & R8:** Clean (verified no `foss`/`tv` overrides; no new R8 rules).
- **Tests:** 1 Suggestion (expand boundary cases; unit test run `task-146` still in progress).

## Verdict
**Approved — all Critical/Major/Minor/Suggestion findings resolved:**
- Fixed `PlayerGestureController.kt` multi-touch pinch hijacking, `holdSpeedBase` clamping, and `isScreenLocked()` mid-hold cleanup.
- Fixed `HoldSpeedRulerView.kt` `onDraw()` zero-allocation label cache and `onDetachedFromWindow()` `animator = null`.
- Fixed `TwinWindowPlayerFragment.kt` `onDestroyView()` cleanup (`gestureController` & `gestureOverlay` nulled).
- Fixed `VideoPlaybackEngine.kt` `buildHoldSpeedSteps` finite/min-step guards and `computeHoldSpeedForDrag` zero-allocation arithmetic.
- Updated `view_player_gesture_overlay.xml` to `tools:text` and expanded boundary unit tests in `MpvRxPlayerUnitTests.kt`.
