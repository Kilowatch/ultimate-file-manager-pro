# Task List: Variable Hold-to-Speed Scrubbing in UFM Media Player

## Setup
- [x] [T001] Add `player_hold_speed_hint` (`"Slide right for faster"`) string resource to `app/src/main/res/values/strings.xml` — required by the upgraded hold-speed HUD layout.
- [x] [T002] Verify no flavour overrides (`app/src/foss/res/`, `app/src/tv/res/`) exist or conflict for `view_player_gesture_overlay.xml` and `fragment_twin_player.xml`.

## Foundation
- [x] [T003] [P] Add pure-Kotlin hold-speed math helpers (`HOLD_SPEED_STEP`, `HOLD_SPEED_MAX`, `buildHoldSpeedSteps`, `computeHoldSpeedForDrag`, `formatHoldSpeed`) to `PlaybackControlMath` in `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/VideoPlaybackEngine.kt` — blocking dependency for controller, overlay, and unit tests.
- [x] [T004] [P] Add unit tests for `buildHoldSpeedSteps`, `computeHoldSpeedForDrag` (normal steps, clamping, reverse left drag, right-edge compression), and `formatHoldSpeed` in `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/MpvRxPlayerUnitTests.kt` (including a quick negative assertion check to prove the new tests can fail before trusting green).
- [x] [T005] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/HoldSpeedRulerView.kt` — custom `View` drawing the frosted track, `#FBBF24` progress fill, `0.25x` tick marks, animated active thumb, and `2x`/`3x`/`4x` labels.

## Feature Implementation
- [x] [T006] [P] Extend `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/PlayerGestureController.kt` to track horizontal `ACTION_MOVE` deltas during `HOLD_SPEED`, map via `PlaybackControlMath.computeHoldSpeedForDrag`, trigger `CLOCK_TICK` haptic feedback on step changes, gate on `isActuallyPlaying()` and `currentZoom <= 1.05f`, isolate other gestures while holding, and expose `cancelHoldSpeed()`.
- [x] [T007] Update `app/src/main/res/layout/view_player_gesture_overlay.xml` to upgrade `holdSpeedPill` with `txtHoldSpeed`, `txtHoldSpeedHint`, and `HoldSpeedRulerView`.
- [x] [T008] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/PlayerGestureOverlayView.kt` to bind `txtHoldSpeedHint` and `holdSpeedRuler`, update `showHoldSpeed(...)`, add `updateHoldSpeed(...)`, and add `setCompactMode(compact: Boolean)` for Twin Window scaling.
- [x] [T009] Wire `isActuallyPlaying`, `getHoldSpeedBase`, `onHoldSpeedChanged`, and `onPause()` `cancelHoldSpeed()` cleanup in `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt`.
- [x] [T010] Add `PlayerGestureOverlayView` (`@+id/gestureOverlay`) to `app/src/main/res/layout/fragment_twin_player.xml` (mobile/tablet only; leave `fragment_twin_player_tv.xml` untouched).
- [x] [T011] Replace `speedDetector` long-press handling in `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TwinWindowPlayerFragment.kt` with `PlayerGestureController` + `PlayerGestureOverlayView` (compact mode) and `onPause()` `cancelHoldSpeed()` cleanup, keeping the controls speed button opening `showSpeedSheet()`.

## Polish & Testing
- [x] [T012] Run `./gradlew testGoogleDebugUnitTest` and verify all unit tests pass.
- [x] [T013] Run `./gradlew assembleGoogleDebug` to verify the mobile Google debug build compiles cleanly.
- [x] [T014] Update `CHANGELOG.md` with a batched `### Changed` / `### Added` entry under the current top version header (no version bump).
- [x] [T015] Run `python -u translate_strings.py verify` to sync translations.
