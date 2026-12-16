# Code Review: Reliable Local & Network Video Playback, One-Time MPV Capability Lock & Cascade-Skip Prevention

## Summary
Four parallel code reviews audited all 14 tasks (`T001–T014`) across JNI/MPV, Proxy/Service, Full-Screen Player/Settings, and Twin Window Video Player. The core architecture is sound, but the review caught **3 Critical** issues (2 compile errors + 1 infinite MPV ↔ Standard fallback loop), **26 Major** issues (engine load races, background probe lifecycle, MPV control wiring in Twin Window, proxy handle leaks and thread races, SMB root `"/"` & backslash edge cases, and Settings UI state when `MPV_SUPPORT_UNKNOWN`), plus **14 Minor** issues and **6 Suggestions**. All findings and suggestions are pre-approved by the user and will be fixed immediately before `T015`.

## Findings

### 🔴 Critical
1. **[NetworkHttpProxyServer.kt:425]** `h?.length()` does not compile — `IRandomAccessFile` exposes `val size: Long`, not `length()`. — *Fix: Use `h?.size ?: 0L`.*
2. **[TwinWindowPlayerFragment.kt:580]** `engine.setVolumePercent(0)` does not exist on `MpvVideoEngine`. — *Fix: Add `setVolumePercent(percent: Int)` and `setMuted(muted: Boolean)` to `MpvVideoEngine` (preserving mute across `loadResolvedMedia`).*
3. **[UFMPlayerActivity.kt:4538-4542, 4692-4711 + UFMPlaybackService.kt:665-668, 823]** Infinite MPV ↔ Standard fallback loop: `prepareAndPlayCurrentOnExoPlayer()` calls `playCurrent()`, which invokes `onTrackChanged()` → `initDualEngineForVideoTrack()` → `trackFallbackState.reset()` → restarts MPV Pro! — *Fix: Add `notifyTrackChanged: Boolean = true` to `UFMPlaybackService.playCurrent()` and pass `false` from `prepareAndPlayCurrentOnExoPlayer()`.*

### 🟠 Major
1. **[MpvVideoEngine.kt:577-595]** Spurious `onPlaybackEnded()` fallthrough when `!hasLoadedCurrentFile && fallbackTriggeredForCurrentLoad`. — *Fix: Return whenever `!hasLoadedCurrentFile`.*
2. **[MpvVideoEngine.kt:581-592]** Premature EOF check `1L..(cachedDurationMs - 3_000L)` misses `cachedPositionMs == 0L`. — *Fix: Check `cachedPositionMs in 0L..(cachedDurationMs - 3_000L)`.*
3. **[MpvVideoEngine.kt:599-613]** `stopPlayback()` does not abandon audio focus or reset `pausedByAudioFocus`. — *Fix: Call `abandonAudioFocus()` and set `pausedByAudioFocus = false` in `stopPlayback()`.*
4. **[MpvVideoEngine.kt:444-448]** Stale-generation load in `loadResolvedMedia()` can unregister an active deterministic `proxyUuid` shared with the newer load. — *Fix: Track `latestRequestedProxyUuid` and skip unregistering if `proxyUuid == latestRequestedProxyUuid && initialized`.*
5. **[SmbPathResolver.kt:45-52, 29-95]** Server-mode `"/"` root override short-circuits share-name extraction, and Windows backslashes (`\`) are not normalized. — *Fix: Normalize `\` → `/` and trim slashes before `takeIf { it.isNotEmpty() }`.*
6. **[NetworkHttpProxyServer.kt:422-443]** Pinned handle leak on `HEAD` requests and failed `fileSize` probes (`probed <= 0L`). — *Fix: Close handle on `probed <= 0L`; schedule idle handle close after `HEAD` when `activeStreamCount == 0`.*
7. **[NetworkHttpProxyServer.kt:209-242]** Concurrent JSON write race on `.tmp` in `savePersistentSessionsAsync()`. — *Fix: Serialize persistence writes on `scheduler` (single-threaded).*
8. **[NetworkHttpProxyServer.kt:244-257, 409-412]** TOCTOU race in `tryReviveSession()`. — *Fix: Use `sessions.putIfAbsent(uuid, revived) ?: revived`.*
9. **[NetworkHttpProxyServer.kt:327-337, 445-470]** Race between `unregister(uuid)` and in-flight `handleClient()`. — *Fix: Add `@Volatile var isClosed = false` on `Session`, set under `synchronized(session)` in `unregister()`/`evictIdleSession()`, and check in `handleClient()` / `getOrCreatePinnedHandleLocked()`.*
10. **[NetworkHttpProxyServerTest.kt:277]** Existing test calls `unregister(uuid)` expecting revival; must be updated to `evictIdleSession(uuid)` in `T015`.
11. **[UFMPlaybackService.kt:1269, 1363-1370]** `extractMetadata()` invokes `onMetadataChanged()` off-main and writes `cachedMediaDurationMs` without `@Volatile` or stale-track guard. — *Fix: Move into `handler.post` guarded by `alive.get() && queueManager.currentItem?.path == item.path`.*
12. **[UFMPlaybackService.kt:758-766, 1276-1293, 1438-1455]** `UFMPlaybackService` still uses legacy `stripSharePrefix()` instead of `SmbPathResolver.resolve()`. — *Fix: Adopt `SmbPathResolver.resolve()`.*
13. **[UFMPlayerActivity.kt:4485-4520, 4551-4562]** Uncancelled engine-load coroutines & missing `activeEngineType` guard allow dual competing streams. — *Fix: Track `engineLoadJob`, cancel on every transition/destroy, and guard `activeEngineType` on `Main`.*
14. **[UFMPlayerActivity.kt:4412-4446, 1643-1658]** `mpvProbeJob` can start MPV while paused/stopped and race with `onResume()`. — *Fix: Require `lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)` before switching.*
15. **[MediaPlayerSettingsActivity.kt:253-272, 500-510 + PlayerPreferencesManager.kt:440-470]** `cardVideoEngine` is visible but unresponsive when `MPV_SUPPORT_UNKNOWN`. — *Fix: Hide `cardVideoEngine` and `cardVideoDecoder` until `isMpvVerifiedSupported()` is `true`.*
16. **[UFMPlayerActivity.kt:1643-1658, 4565-4595]** `onResume()` returning from Settings lacks symmetric `newEngine != activeEngineType` guard, and `switchVideoEngineMidPlayback()` forces play when paused. — *Fix: Use `newEngine != activeEngineType` and preserve `wasPlaying`.*
17. **[UFMPlayerActivity.kt:1052-1064, 4697-4710]** `btnRetrySoftware` misses `failureTracker.reset()`, `pendingAutoPlayOnTrackStart`, `initialSpeed`, and `.coerceAtLeast(0L)`. — *Fix: Align with `handleStandardPlaybackError`.*
18. **[UFMPlayerActivity.kt:240, 3020-3037]** `subtitleDirCache` caches empty lists, is unbounded, and never cleared. — *Fix: Only cache non-empty lists, cap size (32 entries), and clear on Retry/`onNewIntent`/`onDestroy`.*
19. **[TwinWindowPlayerFragment.kt:351-430, 524-531, 1043-1069]** Core controls (`btnMute`, `volumeSeekBar`, `seekBar`, TV D-pad seek/`keyProgressIncrement`, `updateSeek`) not wired to MPV. — *Fix: Wire all controls through active-engine helpers.*
20. **[TwinWindowPlayerFragment.kt:103-107, 117]** Public `isPlaying`, `hasPlayer`, and `showControls()` ignore MPV (breaks side-by-side audio conflict dialog). — *Fix: Use `isActivePlaying()` and `player != null || mpvEngine != null`.*
21. **[TwinWindowPlayerFragment.kt:506-511]** `mpvPaneInUse` lock leak on early return in `startMpvPlayback()`. — *Fix: Release lock on all early returns (or acquire inside `startMpvPlayback` after validation).*
22. **[TwinWindowPlayerFragment.kt:774-792]** `mpvProbeJob` can start MPV while Fragment is paused/backgrounded. — *Fix: Check `isResumed` and fresh `context` on `Main`.*
23. **[TwinWindowPlayerFragment.kt:327-331, 882-894]** Stale async `isPlaying()` on MPV `togglePlayPause()` flashes wrong icon/toast. — *Fix: Compute target `willPlay = !eng.isPlaying()` and update icon/toast from it.*
24. **[TwinWindowPlayerFragment.kt:1110-1139]** `onResume()` unconditionally calls `mpvEngine?.play()`. — *Fix: Track `wasPlayingBeforePause`.*
25. **[TwinWindowPlayerFragment.kt:1141-1158]** `mpvSurfaceView` reference leaked in `onDestroyView()`. — *Fix: Set `mpvSurfaceView = null`.*

### 🟡 Minor
1. **[MpvVideoEngine.kt:555-556]** Move `cachedPlaying = false` / `onPlayingChanged(false)` below ignored `STOP/QUIT/REDIRECT` and `pendingReplaceEndFile` returns.
2. **[MpvVideoEngine.kt:571]** Match `MPV_END_FILE_REASON_EOF` explicitly instead of `else` catch-all.
3. **[MpvVideoEngine.kt:22]** Remove unused `ShareType` import.
4. **[mpv_jni.cpp:213-221]** Add intermediate `ExceptionCheck()` between `GetStaticMethodID` calls in `JNI_OnLoad`.
5. **[proguard-rules.pro:371]** Update comment from `3` to `4` static JNI callbacks.
6. **[SmbPathResolver.kt:35-43, 61, 83]** Make SMB share-name prefix matching case-insensitive (`ignoreCase = true`).
7. **[NetworkHttpProxyServer.kt:670-683, 293-306, 189-203]** Use `SmbPathResolver.resolve()` in `openHandleForSession()`, preserve probed `fileSize` on re-register, refresh `lastAccessMs`, and wrap `loadPersistentSessions()` per-element.
8. **[UFMPlaybackService.kt:248, 362-411, 741-751, 1205]** Reset `failureTracker` & `lastMetadataPath` in `startPlayback()`, avoid holding wake lock on stopped ExoPlayer in MPV mode, capture `val share = networkShare` before spawning `metadataThread`, and use `substringAfterLast('.', "")`.
9. **[PlayerQuickMenuDialog.kt:59-85]** Gate Decoder Mode section on `isMpvAvailable && activeEngine == VideoEngineType.MPV_PRO`.
10. **[SettingsBackupManager.kt:402-413, 814-853]** Skip device-local MPV flags on export as well; use constants instead of hardcoded strings.
11. **[MediaPlayerSettingsActivity.kt:256-289, 500-504]** Always attach click listeners in `onCreate` and manage visibility in `updateVideoEngineSubtitle()`.
12. **[UFMPlayerActivity.kt:1022-1031]** Set `btnClose.nextFocusUpId = if (hasSkip) R.id.btnOpenWith else R.id.btnRetry` on TV.
13. **[TwinWindowPlayerFragment.kt:532-568, 823-831]** Respect `isShowControlsOnRepeat` in MPV mode, hide `bufferingLayout` in `showPlaybackErrorDialog()`, clear `btnRetry` `marginEnd` on TV when sibling buttons are `GONE`, and replace fully-qualified names with imports.

### 🔵 Suggestions
1. **[MpvVideoEngine.kt:599-613]** Reset `cachedPositionMs = 0L`, `cachedDurationMs = 0L`, and emit `onPlayingChanged(false)` if previously playing in `stopPlayback()`.
2. **[MpvNativeBridge.kt:157-161]** Guard listener iteration in JNI callbacks with `runCatching` so one listener throwing never blocks others.
3. **[UFMPlaybackService.kt:665-681]** Guard `prepareAndPlayCurrentOnExoPlayer()` and `stopForExternalVideoEngine()` to dispatch to `handler` if called off the main looper.
4. **[NetworkHttpProxyServer.kt:427-430]** Update `persistentSessions[uuid]` when `fileSize` is successfully probed (`probed > 0L`).
5. **[PlayerPreferencesManager.kt:409-423]** Validate `supportState` in `setMpvDeviceSupport` via `require(...)`.
6. **[TwinWindowPlayerFragment.kt:527-540]** Use `mpvSurfaceView?.keepScreenOn = isPlaying` instead of mutating shared Activity `FLAG_KEEP_SCREEN_ON`, and clamp Long→Int for `SeekBar`.

## Verdict
**Needs changes before merge** — all Critical, Major, Minor, and Suggestion items above will now be implemented prior to `T015`.
