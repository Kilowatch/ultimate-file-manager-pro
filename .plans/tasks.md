# Task List: Fix Android TV Playback Speed Picker Crash

## Foundation
- [x] [T001] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/TvPlaybackSpeedDialog.kt` extending `BasePlayerPanelDialog` — public top-level class with public no-arg constructor, `currentSpeed: Float`, `onSpeedSelected: ((Float) -> Unit)?`, `PRESETS` (`0.25f`..`4.0f`), `TAG = "TvSpeedPicker"`, `panelTitle()` returning `R.string.player_action_speed`, and `buildContent()` rendering `addChipRow` with active speed selection and dismiss-on-select.

## Feature Implementation
- [x] [T002] [P] Update `UFMPlayerActivity.showSpeedSheet()` in `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` (around lines 2697–2711) — replace the anonymous `object : BasePlayerPanelDialog()` with `TvPlaybackSpeedDialog`, wiring `currentSpeed = current` and `onSpeedSelected` to `applyEffectiveSpeed(chosen)` and `PlayerToastHelper.show(...)`, while keeping the Mobile `PlaybackSpeedBottomSheet` path unchanged.

## Polish & Testing
- [x] [T003] [P] Create regression unit test `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/TvPlaybackSpeedDialogTest.kt` — verify `TvPlaybackSpeedDialog` is public, non-anonymous/non-local, has a public zero-arg constructor, exposes all 11 `PRESETS`, and verify via source scan that `UFMPlayerActivity.kt` contains no anonymous `BasePlayerPanelDialog` / `DialogFragment` subclasses.
  - Sub-step (guard red/green check): Confirm the source-scan guard assertion fails if `object : ... BasePlayerPanelDialog()` is present before trusting the green pass.
- [x] [T004] Run `./gradlew.bat testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.dialogs.TvPlaybackSpeedDialogTest"` and verify all assertions pass.
- [x] [T005] Run `./gradlew.bat compileGoogleDebugKotlin` to verify compilation across the debug variant.
- [x] [T006] Update `CHANGELOG.md` under the current top version header (`### Fixed`) with a batched entry describing the Android TV playback speed picker crash fix (no version bump).
