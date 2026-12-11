# Implementation Plan: UFM Media Player Standard-First Startup & Seamless MPV Upgrade

## Goals
Eliminate the 6–7 second startup stall on devices that do not support MPV (such as Android TVs) by always starting video playback immediately on the Standard engine, while seamlessly upgrading to MPV in the background on supported devices.
- Matches [spec.md](file:///F:/Share/UFM/.plans/spec.md) (FR-01 through FR-08, NFR-01 through NFR-03) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md) (Q1–Q6).

## Architecture Overview
1. **3-Mode Engine Preference (`AUTO` default, `STANDARD`, `MPV_PRO`):**
   - `VideoEngineType.AUTO` becomes the default for all new and unset preferences. Both `AUTO` and `MPV_PRO` start playback on `StandardVideoEngine` first and attempt a background MPV upgrade (unless `mpv_auto_disabled_on_device` is `true`). `STANDARD` stays on Standard-only and never upgrades.
   - Selecting `MPV_PRO` in Settings clears `mpv_auto_disabled_on_device` so users can manually retry MPV.
2. **Non-Blocking Background MPV Upgrade (Standard Keeps Playing):**
   - `initDualEngineForVideoTrack()` (`UFMPlayerActivity.kt:3612`) always calls `activateStandardEngineForTrack()` immediately so ExoPlayer starts rendering frames with zero delay.
   - If upgrade is eligible (`AUTO` or `MPV_PRO`, and `!isMpvAutoDisabledOnDevice`), a cancellable coroutine (`mpvUpgradeJob`) checks `MpvNativeBridge.isAvailable()` on `Dispatchers.IO`.
   - If unavailable, it silently sets `mpv_auto_disabled_on_device = true` with no toast and stops.
   - If available, `mpvEngine` initializes and loads in the background while `playerView` (Standard) remains visible and playing. `mpvSurfaceView` is prepared behind `playerView` with MPV muted until handoff.
   - Once `MpvVideoEngine` fires `onReady()`, if the user is actively scrubbing (`isTracking || (isTv && isTvSeeking)`), the handoff is deferred until scrubbing finishes; otherwise it seamlessly swaps to `MPV_PRO`, syncing exact position, play/pause state, and playback speed, then pauses/stops ExoPlayer and updates `txtEngineBadge`.
   - If MPV fails during background init, surface attach, or startup watchdog, `mpvEngine` is silently detached/hidden, `mpv_auto_disabled_on_device = true` is persisted, and Standard continues uninterrupted with no toast.
3. **Quick Menu & Settings Synchronization:**
   - `SettingsActivity` cycles `AUTO` → `STANDARD` → `MPV_PRO` → `AUTO`.
   - `PlayerQuickMenuDialog` receives `isMpvAvailable = MpvNativeBridge.isAvailable() && !isMpvAutoDisabledOnDevice` and disables/greys out the MPV Pro chip (and sets `isFocusable = false` so TV D-pad focus lands on Standard) when unsupported.
   - `SettingsBackupManager` strips `mpv_auto_disabled_on_device` on restore so device-specific hardware capability flags are not carried across devices.

## Files to Create
- None. (New unit tests will be added to existing `PlayerPreferencesManagerTest.kt` and a new or existing viewer unit test file if needed.)

## Files to Modify

### 1. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/VideoPlaybackEngine.kt`
- **What:** Add `AUTO("auto")` to `VideoEngineType` (L7–15) and make `fromValue()` default to `AUTO` instead of `MPV_PRO`.
- **Key details:** Keep `MPV_PRO("mpv_pro")` and `STANDARD("standard")` string values unchanged for backwards compatibility.

### 2. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt`
- **What:** Default `getVideoEngineType()` (L391–395) to `VideoEngineType.AUTO.value`.
- **Key details:** Keep `setVideoEngineType()` (L397–405) clearing `KEY_MPV_AUTO_DISABLED_ON_DEVICE = false` only when `type == VideoEngineType.MPV_PRO` (so `AUTO` respects prior unsupported-device detection, while explicit `MPV_PRO` in Settings allows manual retry).

### 3. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`
- **What:** Update `cardVideoEngine` click cycle (L773–780) and `updateVideoEngineSubtitle()` (L2699–2705) for 3-way selection (`AUTO` → `STANDARD` → `MPV_PRO` → `AUTO`).
- **Key details:** Display `@string/player_engine_auto` for `AUTO`. Existing TV focus/unfocused handling in `attachTvSettingsRowFocus` (`SettingsActivity.kt:3221–3295`) and layouts (`activity_settings.xml`, `activity_settings_tv.xml`) already satisfy Android TV readability standards.

### 4. `app/src/main/res/values/strings.xml`
- **What:** Add `player_engine_auto` string (`"Auto (Standard → MPV Pro)"`).
- **Key details:** No existing English strings are modified, so no `values-*/strings.xml` key deletions are required.

### 5. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`
- **What:** Exclude `mpv_auto_disabled_on_device` when restoring `ufm_player_prefs` (L778–826).
- **Key details:** Prevents a backup from an unsupported TV from disabling MPV on an MPV-capable phone.

### 6. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt`
- **What:** Invoke `callback?.onReady()` when `MPV_EVENT_PLAYBACK_RESTART` / `MPV_EVENT_FILE_LOADED` confirms the video is ready to render, and support silent/background preparation (muted until handoff).
- **Key details:** Keep `startupWatchdogRunnable` (`6_000L` ms) and fatal `vo`/`egl`/`anativewindow` log detection calling `triggerFallbackOnce(...)` so background upgrade failures are caught cleanly without crashing.

### 7. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt`
- **What:** Reverse `initDualEngineForVideoTrack` (L3612–3639) to always start on Standard, add background `mpvUpgradeJob` with scrubbing-aware handoff (`pendingMpvUpgrade`), silent fallback on auto-upgrade failure, and update `openQuickMenu()` (`isMpvAvailable` at L4056).
- **Key details:**
  - Cancel `mpvUpgradeJob` in `onTrackChanged` (L557), `switchVideoEngineMidPlayback` (L3721), `stopPlaybackAndFinish` (L2246), and `onDestroy` (L1286).
  - Defer handoff if `isTracking || (isTv && isTvSeeking)` and trigger deferred handoff when `onStopTrackingTouch` (L1754) or TV seek confirmation (`seekBar.setOnKeyListener` L1783 / `cancelTvSeek` L2101) completes.
  - On background upgrade failure (`onEngineFallbackRequired` while `isAutoUpgradingToMpv`), silently set `setMpvAutoDisabledOnDevice(this, true)`, clean up `mpvEngine`, and leave Standard playing with no toast.

### 8. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerQuickMenuDialog.kt`
- **What:** When `!isMpvAvailable`, set `isFocusable = false` in addition to `isEnabled = false` and `alpha = 0.45f` on the MPV Pro chip (L67–72).
- **Key details:** Ensures Android TV D-pad initial focus lands on the enabled `Standard` chip instead of a disabled chip, while keeping the disabled chip visibly styled with `tv_button_text_selector` (`state_enabled="false"`).

### 9. `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManagerTest.kt`
- **What:** Add Robolectric unit tests for `VideoEngineType.fromValue`, default `AUTO`, 3-way persistence, and `KEY_MPV_AUTO_DISABLED_ON_DEVICE` clearing behavior.

## Data Model
- `VideoEngineType`: `AUTO("auto")` (default), `MPV_PRO("mpv_pro")`, `STANDARD("standard")`.
- `ufm_player_prefs`:
  - `video_engine_type` (String, default `"auto"`)
  - `mpv_auto_disabled_on_device` (Boolean, default `false`)

## Dependencies
- None (uses existing Kotlin coroutines, ExoPlayer/Media3, libmpv JNI, JUnit 4, and Robolectric).

## Test Plan
- **Unit Tests:**
  - `./gradlew testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManagerTest"`
  - `./gradlew testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.*"`
- **Compilation Check:**
  - `./gradlew assembleGoogleDebug` (and `assembleFossDebug` if applicable)
- **Manual Verification:**
  - **Android TV (MPV unsupported):** Open local & SMB video → playback starts immediately on Standard with `STD` badge, no 6–7s stall, no fallback toast; Quick Menu shows MPV Pro chip greyed out/disabled; subsequent videos start on Standard without retrying MPV; selecting MPV Pro in Settings clears the flag and retries once.
  - **Mobile / MPV-capable TV:** Open local & SMB video → playback starts immediately on Standard, then seamlessly upgrades to MPV (`MPV` badge) preserving position, play/pause, and speed; scrubbing during the first 1–2s defers the switch until scrub ends; selecting Standard in Settings or Quick Menu stays on Standard.

## Risks & Mitigations
- **SurfaceView Z-order / Hole-punching during background MPV prepare:** `mpvSurfaceView` behind `playerView` could flicker or obscure ExoPlayer if `SurfaceView` punches through. **Mitigation:** Keep `mpvSurfaceView` `visibility = View.GONE` until `MpvNativeBridge.isAvailable()` succeeds and we are ready to attach, or position `mpvSurfaceView` with `alpha = 0f` / `setZOrderMediaOverlay(false)` while `playerView` renders on top, swapping visibility only at `onReady()` handoff.
- **Audio overlap during handoff:** **Mitigation:** Mute `mpvEngine` (`setPropertyString("mute", "yes")`) during background load and unmute at the exact moment ExoPlayer is paused/stopped.
- **Scrubbing race condition:** **Mitigation:** Check `isTracking || (isTv && isTvSeeking)` right before handoff and re-read latest position/play-state/speed at handoff time.
