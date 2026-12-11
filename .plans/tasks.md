# Task List: UFM Media Player Standard-First Startup & Seamless MPV Upgrade

## Setup
- [x] [T001] Add `player_engine_auto` string resource (`"Auto (Standard → MPV Pro)"`) to `app/src/main/res/values/strings.xml` — needed by Settings UI before updating `SettingsActivity`.

## Foundation
- [x] [T002] [P] Add `AUTO("auto")` to `VideoEngineType` and make `fromValue()` default to `AUTO` in `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/VideoPlaybackEngine.kt` — core enum contract for 3-mode engine selection.
- [x] [T003] [P] Update `PlayerPreferencesManager.getVideoEngineType()` default to `VideoEngineType.AUTO.value` (while keeping `setVideoEngineType()` clearing `KEY_MPV_AUTO_DISABLED_ON_DEVICE` only when `MPV_PRO` is explicitly chosen) in `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt`.
- [x] [T004] Exclude `mpv_auto_disabled_on_device` when restoring `ufm_player_prefs` in `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` so device-specific MPV capability flags do not transfer across devices.

## Feature Implementation
- [x] [T005] Update `cardVideoEngine` click cycle (`AUTO` → `STANDARD` → `MPV_PRO` → `AUTO`) and `updateVideoEngineSubtitle()` in `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt` (matching both Mobile and TV layouts).
- [x] [T006] [P] Ensure `MpvVideoEngine` invokes `callback?.onReady()` when `MPV_EVENT_FILE_LOADED` / `MPV_EVENT_PLAYBACK_RESTART` confirms playback readiness and supports muted background preparation in `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt`.
- [x] [T007] [P] Reverse `initDualEngineForVideoTrack` in `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` so playback always starts immediately on Standard, runs a cancellable background `mpvUpgradeJob` (`AUTO` / `MPV_PRO` when not auto-disabled), defers handoff while scrubbing (`isTracking || (isTv && isTvSeeking)`), syncs position/play-pause/speed on handoff, silently sets `mpv_auto_disabled_on_device = true` on auto-upgrade failure, and passes `isMpvAvailable = MpvNativeBridge.isAvailable() && !isMpvAutoDisabledOnDevice` to `PlayerQuickMenuDialog`.
- [x] [T008] Set `isFocusable = false` alongside `isEnabled = false` and `alpha = 0.45f` on the disabled MPV Pro chip when `!isMpvAvailable` in `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerQuickMenuDialog.kt` so TV D-pad focus lands on the enabled Standard chip.

## Polish & Testing
- [x] [T009] Add Robolectric unit tests for `VideoEngineType.AUTO` default, 3-way persistence, and `KEY_MPV_AUTO_DISABLED_ON_DEVICE` behavior in `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManagerTest.kt` (verify tests fail against old `MPV_PRO` default before trusting green pass).
- [x] [T010] Run unit tests (`.\gradlew.bat testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManagerTest"` and `.\gradlew.bat testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.*"`) and build `.\gradlew.bat assembleGoogleDebug` (and `.\gradlew.bat assembleFossDebug` separately if needed).
- [x] [T011] Update `CHANGELOG.md` (no version bump) with the batched entry for Standard-first startup and seamless MPV upgrade.
- [x] [T012] Run `python -u translate_strings.py verify` to sync translations.
