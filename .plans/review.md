# Code Review: Standard-First Startup & Seamless MPV Upgrade

## Summary
The preferences, backup exclusion, and Settings UI changes (`VideoPlaybackEngine.kt`, `PlayerPreferencesManager.kt`, `SettingsBackupManager.kt`, `SettingsActivity.kt`, `strings.xml`) are clean and well-structured. However, the dual-engine background upgrade and handoff logic in `UFMPlayerActivity.kt` and `MpvVideoEngine.kt` has **2 Critical** and **4 Major** lifecycle/Z-order/audio-focus bugs that must be fixed before merge, plus **1 Major** TV focus issue on disabled rows in `BasePlayerPanelDialog.kt`.

## Findings

### 🔴 Critical
- **[UFMPlayerActivity.kt:3675] `playerView.bringToFront()` hides all player UI controls and breaks SurfaceView layering** — Moving `playerView` (`match_parent` × `match_parent` with `@android:color/black`) to the end of the root `FrameLayout` places it above `topBar`, `controlsLayout`, `gestureOverlay`, `bufferingLayout`, `sideControlsLayout`, and `trackSheetLayout`, obscuring all player controls. Also, two `VISIBLE` `SurfaceView`s (`playerView` and `mpvSurfaceView`) do not reliably layer via `bringToFront()`. — *Suggested fix: Remove `playerView.bringToFront()`. Ensure `mpvSurfaceView` sits before `playerView` in both XML layouts (`activity_ufm_player.xml`, `activity_ufm_player_tv.xml`) or use `setZOrderMediaOverlay` carefully so `playerView` stays above `mpvSurfaceView` while remaining below all UI overlays.*
- **[UFMPlayerActivity.kt:3682-3700, 3745-3758; MpvVideoEngine.kt:395-426] `cancelPendingMpvUpgrade()` unmutes MPV, requests audio focus, and leaves background `loadMedia` / 6s watchdog / proxy alive** — `cancelPendingMpvUpgrade()` calls `mpvEngine?.setMutedForPreload(false)` (which unmutes MPV and calls `requestAudioFocus()`), while `startBackgroundMpvUpgrade()` launches an untracked `lifecycleScope.launch(Dispatchers.IO)` not assigned to `mpvUpgradeJob`. If `loadResolvedMedia` completes after cancel, MPV plays unmuted simultaneously with Standard, or the 6s `startupWatchdogRunnable` fires later when `isAutoUpgradingToMpv == false` and shows an error toast. — *Suggested fix: Add `cancelPreload()` / `stop()` on `MpvVideoEngine` (bumping `loadGeneration`, cancelling `startupWatchdogRunnable`, sending `stop` to libmpv, closing `currentPfd` / unregistering `currentProxyUuid`, and keeping `mutedForPreload = true`). Consolidate `resolveNetworkShareForTrack` inside `mpvUpgradeJob`.*

### 🟠 Major
- **[UFMPlayerActivity.kt:690-715, 3734-3737] `playbackService?.pause()` during MPV handoff triggers `onPlaybackStateChanged(false)`, clearing `FLAG_KEEP_SCREEN_ON` and stopping `hideControlsRunnable`** — `maybeCompleteMpvHandoff()` sets `activeEngineType = VideoEngineType.MPV_PRO` and stops `playbackService`, whose async `onPlaybackStateChanged(false)` does not guard on `activeEngineType == MPV_PRO`. — *Suggested fix: Guard `onPlaybackStateChanged` with `if (activeEngineType == VideoEngineType.MPV_PRO) return@runOnUiThread` and manage `FLAG_KEEP_SCREEN_ON` / `resetHideTimer()` in `onPlayingChanged` for MPV.*
- **[UFMPlayerActivity.kt:1393-1450] `onConfigurationChanged()` detaches `mpvSurfaceView` during background MPV upgrade without re-attaching** — Rotation while `isAutoUpgradingToMpv == true` inflates a new `mpvSurfaceView` (`GONE`), but line 1423 only re-attaches `mpvEngine` when `activeEngineType == MPV_PRO`. Later handoff shows `mpvSurfaceView` with no attached surface (audio with black screen). — *Suggested fix: Cancel and restart background MPV upgrade or re-attach `mpvEngine` to the new `mpvSurfaceView` in `onConfigurationChanged()` when `isAutoUpgradingToMpv` is `true`.*
- **[UFMPlayerActivity.kt:3727-3735; MpvVideoEngine.kt:506-513] Paused handoff & audio focus overlap in `maybeCompleteMpvHandoff()`** — `setMutedForPreload(false)` unconditionally calls `requestAudioFocus()` even when `wasPlaying == false`, and `engine.play()` runs before `playbackService?.pause()`/`stop()`. — *Suggested fix: Pause/stop `playbackService` before unmuting/playing `mpvEngine`, and only call `requestAudioFocus()` in `setMutedForPreload(false)` when `cachedPlaying` is `true`.*
- **[UFMPlayerActivity.kt:2255-2271] `stopPlaybackAndFinish()` does not cancel `mpvUpgradeJob`** — Violates the plan requirement to cancel `mpvUpgradeJob` on player exit. — *Suggested fix: Call `cancelPendingMpvUpgrade()` in `stopPlaybackAndFinish()`.*
- **[BasePlayerPanelDialog.kt:180-182; PlayerQuickMenuDialog.kt:150, 163, 176] Disabled `addActionRow` items remain D-pad focusable on TV** — `Chapters`, `Video Tuning`, and `Shaders` rows stay focusable when disabled, causing yellow focus fill with low-contrast `@color/tv_text_secondary` text. — *Suggested fix: Set `isFocusable = enabled` in `BasePlayerPanelDialog.addActionRow`.*

### 🟡 Minor
- **[UFMPlayerActivity.kt:3723] Handoff position sync skips `0L`** — `currentPos > 0L` skips seeking back to `0L` if user paused at `0:00` while MPV preloaded past `500ms`. Change to `currentPos >= 0L`.
- **[UFMPlayerActivity.kt:3831-3838] Unchecked track-change race in `activateStandardEngineForTrack()`** — `playbackService?.seekTo(resumeMs)` after `Dispatchers.IO` does not verify `currentTrackInfo?.path == trackInfo.path`.
- **[MpvVideoEngine.kt:209-216] `onLog` fatal handler bypasses `triggerFallbackOnce()`** — Calls `callback?.onEngineFallbackRequired(...)` directly, leaving `startupWatchdogRunnable` active.
- **[UFMPlayerActivity.kt:1776-1794] TV `seekBar.setOnKeyListener` missing `MPV_PRO` seek branch** — `DPAD_CENTER`/`ENTER` only routes to `playbackService?.seekTo(target)`.
- **[MpvVideoEngine.kt:221-278] `MpvVideoEngine.initialize()` runs file I/O and native init on `Dispatchers.Main`** — Font config copy and `MpvNativeBridge.init()` run synchronously on main thread inside `startBackgroundMpvUpgrade()`.
- **[BasePlayerPanelDialog.kt:201] `HorizontalScrollView` in `addChipRow` is focusable by default** — Set `isFocusable = false` so `findFirstFocusable` reaches child chips directly on TV.
- **[PlayerQuickMenuDialog.kt:56, 67-73] Disabled MPV chip selected-state guard** — Guard `isSelected` with `isMpvAvailable` so an unavailable MPV chip never renders selected.
- **[SettingsBackupManager.kt:812, 817] Target device's own `mpv_auto_disabled_on_device` is wiped on restore** — `editor.clear()` clears the target device's existing flag; preserving it avoids one extra probe.
- **[activity_settings.xml:5274; activity_settings_tv.xml:2913] Static XML subtitle default still references `player_engine_mpv_pro`** — Update XML `android:text` to `@string/player_engine_auto`.
- **[PlayerPreferencesManagerTest.kt:63, 117-141] Pre-existing assertion mismatch in `testSubtitleStyleDefaults` & incomplete `fromValue`/flag assertions** — Add valid `"auto"`/`"mpv_pro"`/`"standard"` `fromValue` assertions and `isMpvAutoDisabledOnDevice` default `false` + `setMpvAutoDisabledOnDevice(false)` assertions, plus plain-JUnit `VideoEngineType` tests in `MpvRxPlayerUnitTests.kt`.

### 🔵 Suggestions
- **[UFMPlayerActivity.kt:3642-3700]** Consolidate `resolveNetworkShareForTrack` into `mpvUpgradeJob` so one `Job.cancel()` cancels the entire preload pipeline.
- **[UFMPlayerActivity.kt:605-653]** Reset MPV state (`pause`, `detachSurface`, `mpvSurfaceView.visibility = GONE`, `activeEngineType = STANDARD`) when switching from a video track to an audio-only track.
- **[SettingsBackupManager.kt:285, 817]** Make `PREFS_NAME` and `KEY_MPV_AUTO_DISABLED_ON_DEVICE` `internal const val` in `PlayerPreferencesManager.kt` instead of duplicating string literals.

## Checklist Coverage
- **Kotlin Correctness:** Clean on `PlayerPreferencesManager.kt`, `VideoPlaybackEngine.kt`, `SettingsActivity.kt`, `SettingsBackupManager.kt`; issues found in `UFMPlayerActivity.kt` / `MpvVideoEngine.kt` (`bringToFront`, `cancelPendingMpvUpgrade`, `onLog`).
- **Coroutines & Flow:** Issues found in `startBackgroundMpvUpgrade()` untracked coroutine and `activateStandardEngineForTrack()` post-IO track guard.
- **XML Views, Layouts & UFMStandard:** `SettingsActivity` / `PlayerQuickMenuDialog` mostly clean; 1 Major TV focus issue on disabled `addActionRow` in `BasePlayerPanelDialog.kt`.
- **Android Lifecycle & Architecture:** Issues found in `onPlaybackStateChanged`, `onConfigurationChanged`, and `stopPlaybackAndFinish()`.
- **UFM Conventions, Flavours & R8:** Clean (`strings.xml`, `values-*/strings.xml`, `app/src/foss/res/`, `SettingsBackupManager.kt`).
- **Tests:** No `android.util.Log` in pure-Kotlin value classes; `PlayerPreferencesManagerTest` needs additional assertions and `MpvRxPlayerUnitTests` can cover `VideoEngineType.fromValue` in plain JUnit.

## Verdict
**Needs changes before merge** — fix the 2 Critical and 5 Major findings above before proceeding to `/securitycheck`.
