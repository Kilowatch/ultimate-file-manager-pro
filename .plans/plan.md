# Implementation Plan: Reliable Local & Network Video Playback, One-Time MPV Capability Lock & Cascade-Skip Prevention

## Goals
Deliver all requirements and success criteria in `.plans/spec.md`:
1. **One-Time Permanent MPV Capability Check (Zero Extra Streams):** Probe MPV native support at most once per device while the first video plays on Standard Engine (without opening any extra/duplicate network stream). Permanently lock unsupported devices to **Standard Engine** (hiding/disabling MPV options everywhere, even after backup restore), and make **MPV Pro** the direct default engine on supported devices (removing legacy `AUTO` background-upgrade mode).
2. **Seamless Engine Changeover:** Never skip to the next video and never pause/stall the currently playing video during the one-time check or any engine fallback/switch (on both local/SAF and network videos).
3. **True EOF-Only Auto-Advance & Inactive-Engine Isolation:** Plumb `mpv_event_end_file.reason` and `error` through JNI so `STOP`, `QUIT`, `REDIRECT`, and `ERROR` never trigger `onPlaybackEnded()`. Guard against premature truncated network EOF and inactive-engine callbacks.
4. **Fix Network Stream Path, `fileSize=0`, and Connection Exhaustion:** Fix `trackInfo.remotePath` vs `trackInfo.path` confusion, probe unknown file sizes before HTTP Range calculation, store `shareRemotePath` in proxy persistent sessions, separate explicit `unregister()` from idle eviction, prevent `UFMPlaybackService` from opening an ExoPlayer network stream when MPV Pro is active, fix `extractMetadata` wrong-thread access and redundant network connections, and fix + cache `scanNetworkSubtitles` for SMB server mode.
5. **Bounded 3-Consecutive-Failure Circuit Breaker:** Cap Auto-Skip on Error at 3 consecutive failures before showing the playback error dialog (**Retry / Skip / Close**), resetting to `0` on any successful playback.
6. **Twin Window Video Player Parity & Android TV Readability:** Bring `TwinWindowPlayerFragment` to parity (one-time MPV check, direct MPV/Standard playback, fallback without pause, error dialog on network/local failure) and ensure Android TV Focused / Selected / Unfocused readability and D-pad focus wiring across all touched dialogs and settings.

---

## Architecture Overview

```mermaid
flowchart TD
    A[Video Track Selected] --> B{MpvDeviceSupport?}
    B -->|UNSUPPORTED| C[Start Directly on Standard Engine<br/>Never probe MPV again]
    B -->|UNKNOWN - First Video Ever| D[Start on Standard Engine - 1 stream]
    D --> E[One-time IO probe: MpvNativeBridge.isAvailable + nativeProbeInit<br/>Zero streams opened]
    E -->|Supported| F[Persist SUPPORTED & default=MPV_PRO<br/>Close Standard stream first, then resume SAME video on MPV Pro at currentPos]
    E -->|Unsupported| G[Persist UNSUPPORTED & lock=STANDARD<br/>Current video keeps playing uninterrupted]
    B -->|SUPPORTED| H{User Engine Pref?}
    H -->|MPV_PRO / legacy AUTO| I[Start Directly on MPV Pro - 1 stream<br/>Service skips ExoPlayer prepare]
    H -->|STANDARD| J[Start Directly on Standard Engine - 1 stream]
    I -->|Mid-playback / decode ERROR| K{Standard fallback tried?}
    K -->|No| L[Stop MPV, resume SAME video on Standard at currentPos]
    K -->|Yes| M[ConsecutiveFailureTracker]
    M -->|count < 3 & Auto-Skip ON| N[Skip to Next]
    M -->|count >= 3 or Auto-Skip OFF| O[Show Playback Error Dialog<br/>Retry / Skip / Close]
```

### Key Architectural Decisions
1. **Zero-Stream Native Capability Probe (`MpvNativeBridge.probeContextInit()`):** Instead of opening a second video stream on `MpvVideoEngine` to test MPV support, add a lightweight native JNI probe (`nativeProbeInit`) that creates an isolated `mpv_handle` with `vo=null` and `ao=null`, calls `mpv_initialize()`, and immediately destroys it. Result is persisted in `ufm_player_prefs` under `mpv_device_support` (`-1 = UNSUPPORTED`, `0 = UNKNOWN`, `1 = SUPPORTED`).
2. **Eliminate Dual-Stream Startup:** Remove `startBackgroundMpvUpgrade()` and `maybeCompleteMpvHandoff()` from `UFMPlayerActivity`. Add `externalVideoEngineActive` coordination on `UFMPlaybackService` so when MPV Pro is active for a video track, `UFMPlaybackService.playCurrent()` manages queue, MediaSession, and notification **without** preparing/opening a competing ExoPlayer network stream.
3. **JNI `MPV_EVENT_END_FILE` Reason Plumbing:** Update `mpv_jni.cpp` to dispatch `onMpvEndFile(reason: Int, error: Int)` whenever `MPV_EVENT_END_FILE` arrives. `MpvVideoEngine` only treats `MPV_END_FILE_REASON_EOF (0)` after `hasLoadedCurrentFile == true` (and non-truncated position) as natural completion; `STOP/QUIT/REDIRECT` are ignored, and `ERROR` triggers fallback/error handling — never auto-advance.
4. **Single Source of Truth for SMB Server-Mode Paths:** Introduce pure Kotlin `SmbPathResolver` (plain-JUnit testable, zero `android.util.Log`) used by `UFMPlayerActivity`, `UFMPlaybackService`, `MpvVideoEngine`, `scanNetworkSubtitles`, and `TwinWindowPlayerFragment`. Always treat `QueueItem.path` as the file path and `QueueItem.remotePath` as the optional share-root override.
5. **Proxy Session Safety & Size Probing:** In `NetworkHttpProxyServer`, probe `handle.length()` when `session.fileSize <= 0`, avoid returning 1-byte ranges for unknown sizes, persist `shareRemotePath` in `PersistentSession`, and separate `unregister(uuid)` (removes from both `sessions` and `persistentSessions`) from `evictIdleSession(uuid)` (removes from `sessions` only).
6. **Pure `ConsecutiveFailureTracker`:** Shared 3-failure circuit breaker (plain-JUnit testable) used by `UFMPlayerActivity` and `UFMPlaybackService`.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/ConsecutiveFailureTracker.kt` — Bounded Auto-Skip Circuit Breaker
- **What:** Pure Kotlin state tracker enforcing max 3 consecutive auto-skips (FR-09).
- **Key details:**
  - `class ConsecutiveFailureTracker(val maxConsecutiveFailures: Int = 3)`
  - `fun recordFailure(): Boolean` — increments failure count; returns `true` while `count < maxConsecutiveFailures`, `false` when `count >= maxConsecutiveFailures` (circuit breaker trips).
  - `fun recordSuccess()` — resets count to `0`.
  - `fun reset()` — resets count to `0`.
  - Zero `android.util.Log` calls so plain JUnit tests run cleanly.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbPathResolver.kt` — Unified SMB Server-Mode / Share-Mode Path Resolver
- **What:** Pure Kotlin helper resolving `(effectiveShare: NetworkShare, relativeFilePath: String)` and `(effectiveShare, parentDir)` without double-stripping or empty-path corruption (FR-07).
- **Key details:**
  - `data class ResolvedNetworkTarget(val share: NetworkShare, val filePath: String)`
  - `fun resolve(share: NetworkShare, shareRootOverride: String?, filePath: String): ResolvedNetworkTarget`
  - Handles `share.type == ShareType.SMB && share.isServerMode` by determining `basePath` from `shareRootOverride` (if non-blank) → `share.remotePath` (if non-blank) → first segment of `filePath`, then stripping `prefix/` once (never stripping a file name into `""`).
  - Handles non-SMB / share-mode SMB cleanly without mangling paths.
  - Zero `android.util.Log` calls for plain JUnit testing.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/engine/ConsecutiveFailureTrackerTest.kt` — Unit Tests for Circuit Breaker
- **What:** Plain JUnit tests verifying 1st/2nd failures allow auto-skip, 3rd consecutive failure trips breaker, `recordSuccess()` resets counter, and single-item queue edge cases.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/network/SmbPathResolverTest.kt` — Unit Tests for SMB Path Resolution
- **What:** Plain JUnit tests verifying SMB server mode (with/without `shareRootOverride`, nested subfolders, folder matching share name, leading slashes, single-segment guard), SMB share mode, FTP/SFTP/WebDAV passthrough, and parent directory resolution for subtitle scanning.

---

## Files to Modify

### 1. Native JNI & MPV Engine

#### `app/src/main/cpp/mpv_jni.cpp` — Plumb `MPV_EVENT_END_FILE` reason/error + lightweight capability probe
- **What:**
  - Cache `g_mid_on_end_file = env->GetStaticMethodID(cls, "onMpvEndFile", "(II)V")` in `JNI_OnLoad` (around lines 190–200).
  - In `event_loop()` (lines 108–170), add explicit `else if (event->event_id == MPV_EVENT_END_FILE)` branch reading `mpv_event_end_file *ef = static_cast<mpv_event_end_file *>(event->data)` and calling `onMpvEndFile(ef->reason, ef->error)`.
  - Add `Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeProbeInit(JNIEnv*, jclass)`: creates a local `mpv_handle *probe = mpv_create()`, sets `vo=null`, `ao=null`, calls `mpv_initialize(probe)`, calls `mpv_terminate_destroy(probe)`, returns `JNI_TRUE` iff `rc >= 0`. Completely isolated from `g_mpv`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvNativeBridge.kt` — Expose end-file reason & probe
- **What:**
  - Add constants `MPV_END_FILE_REASON_EOF = 0`, `MPV_END_FILE_REASON_STOP = 2`, `MPV_END_FILE_REASON_QUIT = 3`, `MPV_END_FILE_REASON_ERROR = 4`, `MPV_END_FILE_REASON_REDIRECT = 5`.
  - Add `fun onEndFile(reason: Int, error: Int) {}` to `EventListener` and `@JvmStatic fun onMpvEndFile(reason: Int, error: Int)`.
  - Add `external fun nativeProbeInit(): Boolean` and `fun probeDeviceSupport(): Boolean = isAvailable() && runCatching { nativeProbeInit() }.getOrDefault(false)`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt` — True EOF detection, stop safety, proxy UUID fix, path resolution
- **What:**
  - Replace `MPV_EVENT_END_FILE` handling in `onEvent()` with `override fun onEndFile(reason: Int, error: Int)` (lines 147–160):
    - `STOP`, `QUIT`, `REDIRECT`: clear `pendingReplaceEndFile`, ignore (never call `onPlaybackEnded()`, never retry/fallback).
    - `ERROR`: never call `onPlaybackEnded()`; call `trySoftwareDecodeFallbackOrTrigger("MPV stream/decode error ($error)")`.
    - `EOF`: if `pendingReplaceEndFile` → swallow; if `!hasLoadedCurrentFile` → `trySoftwareDecodeFallbackOrTrigger(...)`; if `cachedDurationMs > 5_000L && cachedPositionMs in 1L..(cachedDurationMs - 3_000L)` (premature mid-stream truncated EOF) → `triggerFallbackOnce("Stream ended prematurely at ${cachedPositionMs}ms / ${cachedDurationMs}ms")`; else genuine EOF → `cancelStartupWatchdog()` + `callback?.onPlaybackEnded()`.
  - Fix `cancelPreload()` / add `stopPlayback()` (lines 564–576): set `pendingReplaceEndFile = true` and `hasLoadedCurrentFile = false` before `command("stop")`.
  - Fix deterministic proxy UUID race in `loadResolvedMedia()` (lines 452–455): only call `NetworkHttpProxyServer.unregister(prev)` if `prev != null && prev != proxyUuid`.
  - Fix `resolvePlayableUrlOffMain()` (lines 484–514): use `SmbPathResolver.resolve(share, null, rawRemote)` (no double-stripping) and fail cleanly if resolved `filePath` is blank.

---

### 2. Preferences, Capability Lock, Backup & Settings UI

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt` — One-time persisted MPV capability & effective engine resolution
- **What:**
  - Add `KEY_MPV_DEVICE_SUPPORT = "mpv_device_support"` with constants `MPV_SUPPORT_UNKNOWN = 0`, `MPV_SUPPORT_SUPPORTED = 1`, `MPV_SUPPORT_UNSUPPORTED = -1`.
  - Add `getMpvDeviceSupport(context): Int`, `setMpvDeviceSupport(context, state: Int)`, `isMpvPermanentlyUnsupported(context): Boolean`, `isMpvVerifiedSupported(context): Boolean`.
  - Update `getVideoEngineType(context)` / add `getEffectiveVideoEngineType(context)`:
    - If `MPV_SUPPORT_UNSUPPORTED` → always `VideoEngineType.STANDARD`.
    - If `MPV_SUPPORT_UNKNOWN` → `VideoEngineType.STANDARD` (until one-time probe completes).
    - If `MPV_SUPPORT_SUPPORTED` → `STANDARD` if explicitly saved as `"standard"`, otherwise `MPV_PRO` (cleanly migrating legacy `"auto"`).
  - Update `setVideoEngineType(context, type)`: if `MPV_SUPPORT_UNSUPPORTED`, ignore attempts to set `MPV_PRO` and force `STANDARD`; never reset `MPV_SUPPORT_UNSUPPORTED`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` — Preserve device-local MPV capability lock on restore
- **What:**
  - At lines 813–838 (`performRestore`), preserve `mpv_device_support` from the target device alongside `mpv_auto_disabled_on_device` and skip restoring `mpv_device_support` from backup JSON so backups from MPV-capable devices never unlock MPV on unsupported devices.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/MediaPlayerSettingsActivity.kt` — Hide MPV option on unsupported devices; 2-way toggle on supported devices
- **What:**
  - In `cardVideoEngine` setup (lines 253–266) and `refreshAllStates()` (lines 353–354):
    - If `PlayerPreferencesManager.isMpvPermanentlyUnsupported(this)`: set `cardVideoEngine.visibility = View.GONE` (and `cardVideoDecoder.visibility = View.GONE` since decoder mode is MPV-only) so unsupported devices never display or allow re-enabling MPV.
    - If supported (or unknown): clicking `cardVideoEngine` toggles between `VideoEngineType.MPV_PRO` and `VideoEngineType.STANDARD` (removing `VideoEngineType.AUTO` from the cycle).
  - Update `updateVideoEngineSubtitle()` (lines 489–496) to display `player_engine_mpv_pro` or `player_engine_standard` via `getEffectiveVideoEngineType(this)`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerQuickMenuDialog.kt` — Hide Engine Switcher on unsupported devices
- **What:**
  - At lines 58–78: when `!isMpvAvailable` (i.e. `isMpvPermanentlyUnsupported`), omit the Engine Switcher section completely instead of showing a disabled MPV Pro chip.

---

### 3. Network Proxy Server

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkHttpProxyServer.kt` — Size probing, `shareRemotePath` persistence, clean `unregister`
- **What:**
  - Add `val shareRemotePath: String = ""` to `PersistentSession` (lines 48–56) and serialize/deserialize it in `loadPersistentSessions()` / `savePersistentSessionsAsync()` (lines 182–239). In `tryReviveSession()` (lines 241–249), if `meta.shareRemotePath.isNotEmpty()`, copy `share.copy(remotePath = meta.shareRemotePath)`.
  - Separate `unregister(uuid)` (lines 314–320) from `evictIdleSession(uuid)`:
    - `unregister(uuid)` removes `uuid` from BOTH `sessions` AND `persistentSessions` (and schedules async save) so closed/stopped MPV sessions are never resurrected by lingering HTTP requests.
    - `evictIdleSession(uuid)` (used by `scheduleSessionEviction()` at lines 655–666) removes from `sessions` only, preserving `persistentSessions` for external-player revival.
  - Probe unknown `fileSize <= 0L`: in `streamResponse()` (lines 445–485) and `sendHeadResponse()` (lines 560–575), if `session.fileSize <= 0L`, open the pinned handle first and update `session.fileSize = handle.length()` if `> 0L` before calling `parseRange()`. If still `<= 0L`, respond with `404`/`502` or un-ranged stream instead of `Content-Length: 1`.
  - Reject blank `path` in `register()` / `openHandleForSession()` with a clear log instead of attempting `smbOpenFile(..., "")`.

---

### 4. Full-Screen Media Player & Playback Service

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlaybackService.kt` — Single-stream coordination, metadata fixes, circuit breaker
- **What:**
  - Add `@Volatile var externalVideoEngineActive: Boolean = false` and `fun prepareAndPlayCurrentOnExoPlayer(startPositionMs: Long = 0L)`:
    - In `playCurrent()` (lines 657–781): when `item.isVideo && externalVideoEngineActive`, update queue/MediaSession/notification and invoke `playbackCallback?.onTrackChanged(item)` **without** building `UfmMedia3DataSource` or calling `exoPlayer.prepare()` / `play()`.
    - When `prepareAndPlayCurrentOnExoPlayer(startPositionMs)` is called (Standard Engine active or MPV → Standard fallback), build the MediaSource, seek to `startPositionMs` if `> 0`, and start playback immediately (`playWhenReady = true`).
  - Populate `fileSize` for ALL playlist items in `startPlayback()` (lines 374–387) using `PlaylistCache.sizesMap` (not only `startIndex`).
  - Fix `extractMetadata(item)` (lines 1154–1321):
    - Post `playbackCallback?.onProgressUpdate(...)` at line 1310 onto `handler.post { ... }` so `player?.currentPosition` is never read on the `"metadata-extract"` thread.
    - Deduplicate calls between `playCurrent()` (`:771`) and `onMediaItemTransition()` (`:861`).
    - Skip `buildRandomAccessFile` + `MediaMetadataRetriever` for network video tracks (`networkShare != null && item.isVideo`) so no extra SMB/FTP connection is opened per video track.
  - Replace unbounded `consecutiveErrorCount < queueManager.size` in unbound `onPlayerError` (`:846–855`) with `ConsecutiveFailureTracker(3)`, resetting on `onIsPlayingChanged(true)`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` — Direct engine start, one-time zero-stream probe, seamless fallback, circuit breaker, subtitle scan fix
- **What:**
  - **Remove dual-stream background upgrade:** Delete `startBackgroundMpvUpgrade()`, `maybeCompleteMpvHandoff()`, `cancelPendingMpvUpgrade()`, and related preload flags (`isAutoUpgradingToMpv`, `mpvReadyForHandoff`, `pendingMpvHandoffTrackPath`).
  - **Update `initDualEngineForVideoTrack(trackInfo)` (`:4339–4382`):**
    - Check `val support = PlayerPreferencesManager.getMpvDeviceSupport(this)`:
      - `MPV_SUPPORT_UNSUPPORTED`: set `playbackService?.externalVideoEngineActive = false`; start directly on Standard Engine (`activateStandardEngineForTrack`). Never probe MPV.
      - `MPV_SUPPORT_UNKNOWN`: set `playbackService?.externalVideoEngineActive = false`; start directly on Standard Engine (`activateStandardEngineForTrack`) and launch a single one-time `Dispatchers.IO` coroutine calling `MpvNativeBridge.probeDeviceSupport()`:
        - If `UNSUPPORTED`: persist `MPV_SUPPORT_UNSUPPORTED` (lock to `STANDARD`). Current video continues uninterrupted on Standard Engine.
        - If `SUPPORTED`: persist `MPV_SUPPORT_SUPPORTED` (and set default engine `MPV_PRO` if not explicitly `STANDARD`). If the user hasn't explicitly chosen `STANDARD` and the same video is still active, **sequentially** capture `currentPos`, `currentSpeed`, and `wasPlaying`, close/stop ExoPlayer's stream first (`playbackService?.externalVideoEngineActive = true` + `stop()`), and immediately resume the **same video** on MPV Pro at `currentPos` in playing state (zero concurrent streams, never skipping or pausing).
      - `MPV_SUPPORT_SUPPORTED`: check `PlayerPreferencesManager.getEffectiveVideoEngineType(this)`:
        - `MPV_PRO`: set `playbackService?.externalVideoEngineActive = true`; start directly on MPV Pro (`activateMpvEngineForTrack`).
        - `STANDARD`: set `playbackService?.externalVideoEngineActive = false`; start directly on Standard Engine (`activateStandardEngineForTrack`).
  - **Fix `trackInfo.remotePath` vs `trackInfo.path` bugs** at `:4525` (`activateMpvEngineForTrack`) and `:1084` (`openCurrentTrackWithExternalPlayer`):
    - Use `SmbPathResolver.resolve(rawShare, trackInfo.remotePath ?: remotePathExtra, trackInfo.path)`.
  - **Fix `onPlaybackEnded()` (`:4680`):** Guard `if (activeEngineType != VideoEngineType.MPV_PRO) return` so inactive-engine events can never advance the queue.
  - **Fix seamless fallback in `onEngineFallbackRequired()` (`:4718–4747`) and `handleStandardPlaybackError()` (`:917–942`):**
    - Guard `if (activeEngineType != VideoEngineType.MPV_PRO) return` in `onEngineFallbackRequired()`.
    - On MPV → Standard fallback: capture `pos = activeVideoEngine?.getCurrentPositionMs()?.coerceAtLeast(0L) ?: 0L`, set `playbackService?.externalVideoEngineActive = false`, set `pendingAutoPlayOnTrackStart = true`, stop MPV cleanly, call `activateStandardEngineForTrack(track, overrideStartMs = pos)` + `playbackService?.prepareAndPlayCurrentOnExoPlayer(pos)` so the same video resumes playing without pausing or skipping.
    - On Standard → MPV fallback (`handleStandardPlaybackError`): only attempt if `PlayerPreferencesManager.isMpvVerifiedSupported(this)` (never on unsupported devices!), passing `overrideStartMs = playbackService?.currentPosition?.coerceAtLeast(0L)` and `pendingAutoPlayOnTrackStart = true`.
  - **Add `ConsecutiveFailureTracker(3)` to `handleUnrecoverablePlaybackError()` (`:944–969`):**
    - Reset tracker on active playback start (`onPlayingChanged(true)` in both Standard and MPV callbacks).
    - When `autoSkipOnError` is enabled and `queueSize > 1`: call `failureTracker.recordFailure()`. Only auto-skip if it returns `true` (failures 1 & 2); on the 3rd consecutive failure, reset tracker and call `showPlaybackErrorDialog(...)`.
  - **Fix D-pad focus wiring in `showPlaybackErrorDialog()` (`:980–1068`):**
    - Dynamically wire `nextFocusRight`/`nextFocusLeft`/`nextFocusDown`/`nextFocusUp` when `btnRetrySoftware` or `btnSkipNext` is `GONE` so TV D-pad navigation is seamless.
  - **Fix & cache `scanNetworkSubtitles()` (`:2988–3006`):**
    - Use `SmbPathResolver.resolve(rawShare, trackInfo.remotePath ?: remotePathExtra, videoPath)` to compute the effective share + relative parent directory.
    - Cache directory listings in a session-scoped `Map<String, List<NetworkFile>>` keyed by `"${effectiveShare.id}:${effectiveShare.remotePath}:$parentDir"` so navigating a folder does not reopen SMB/FTP directory listings on every track.

---

### 5. Twin Window Video Player Parity

#### `app/src/main/res/layout/fragment_twin_player.xml` & `app/src/main/res/layout/fragment_twin_player_tv.xml` — Add MPV surface view
- **What:** Add `<SurfaceView android:id="@+id/mpvSurfaceView" ... android:visibility="gone" />` alongside `playerView` so Twin Window can render MPV Pro video natively on supported devices.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TwinWindowPlayerFragment.kt` — MPV support, one-time probe, seamless fallback, error dialog
- **What:**
  - Read `PlayerPreferencesManager.getMpvDeviceSupport(ctx)` and `getEffectiveVideoEngineType(ctx)`:
    - `MPV_SUPPORT_UNKNOWN`: start on ExoPlayer and run the same zero-stream one-time `MpvNativeBridge.probeDeviceSupport()` check in IO; if unsupported, keep playing uninterrupted on ExoPlayer; if supported (and user did not choose Standard), close ExoPlayer's stream first and resume the same video on MPV Pro at `currentPos` without pausing.
    - `MPV_SUPPORT_SUPPORTED` + `MPV_PRO`: play video via `MpvVideoEngine` using `SmbPathResolver.resolve(...)`, with seamless single-track fallback to ExoPlayer at current position if MPV fails (never pausing or skipping).
    - `MPV_SUPPORT_UNSUPPORTED` or `STANDARD`: play via ExoPlayer using `SmbPathResolver.resolve(...)`.
  - Replace silent error swallowing in `onPlayerError()` (`:579–582`) with `showPlaybackErrorDialog()` using `dialog_playback_error` / `dialog_playback_error_tv` (Retry / Close, with full Android TV D-pad focus & frosted readability compliance).
  - Properly release `mpvEngine` in `onDestroyView()`.

---

### 6. Unit Tests

#### `app/src/test/java/za/kilowatch/ultimatefilemanager/network/NetworkHttpProxyServerTest.kt`
- Update `evictedSessionRevivesTransparentlyFromPersistentMetadata` to call `evictIdleSession(uuid)` instead of `unregister(uuid)`.
- Add tests for:
  - `unregisterRemovesPersistentSessionAndPreventsRevival`
  - `revivedSmbServerModeSessionPreservesShareRemotePath`
  - `unknownFileSizeProbesHandleLengthBeforeServingRange`

#### `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/MpvRxPlayerUnitTests.kt`
- Update `videoEngineType_defaultsToAutoAndParsesAllValues` to reflect migration behavior and add tests for `ConsecutiveFailureTracker` / `SmbPathResolver` if not in separate test files.

---

## Data Model

### SharedPreferences (`ufm_player_prefs`)
| Key | Type | Values | Backup/Restore |
|---|---|---|---|
| `mpv_device_support` | `Int` | `0` (`UNKNOWN`), `1` (`SUPPORTED`), `-1` (`UNSUPPORTED`) | **Device-local** — skipped during restore in `SettingsBackupManager` |
| `video_engine_type` | `String` | `"mpv_pro"`, `"standard"` (legacy `"auto"` resolved to `"mpv_pro"` when supported, `"standard"` when unsupported) | Exported/restored; clamped to `"standard"` on unsupported devices |

### `NetworkHttpProxyServer.PersistentSession`
Add field `val shareRemotePath: String = ""` (serialized in `proxy_streaming_sessions.json` with `optString("shareRemotePath", "")` for backwards compatibility with existing JSON files).

---

## Dependencies
- No new third-party dependencies. Uses existing bundled `libmpv` (`mpv_jni.cpp`), Media3/ExoPlayer, and existing SMB/FTP/WebDAV/Cloud share clients.

---

## Test Plan
1. **Plain JUnit / Robolectric Automated Tests:**
   - `.\gradlew.bat :app:testMobileGoogleDebugUnitTest --tests "*.ConsecutiveFailureTrackerTest" --tests "*.SmbPathResolverTest" --tests "*.NetworkHttpProxyServerTest" --tests "*.MpvRxPlayerUnitTests"`
2. **Build Verification (Native C++ + Kotlin across flavours):**
   - `.\gradlew.bat :app:assembleTvFossDebug` (verifies `mpv_jni.cpp` NDK compilation + TV/FOSS flavour)
   - `.\gradlew.bat :app:assembleMobileGoogleDebug` (verifies Mobile/Google flavour)
3. **Device Verification on `192.168.10.196:5555` (Android TV, FOSS debug):**
   - Install `tvFossDebug` APK and play a multi-video SMB server-mode folder (`/MM/MM (1).mp4` ... `MM (15).mp4`) and an FTP folder:
     - Verify 1st video starts on Standard while one-time probe runs (zero extra streams, no pause/skip).
     - Verify subsequent videos start directly on MPV Pro (or Standard if unsupported) with **zero** `Failed to open pinned handle for `, **zero** `mount share 'MM' failed`, **zero** `Player is accessed on the wrong thread`, and **zero** SMB `maximum number of connections` errors.
     - Verify videos play past the initial seconds to true completion and auto-advance cleanly.
     - Verify disconnecting the server / simulating errors stops after 3 consecutive failures and shows the TV error dialog with D-pad focusable Retry / Skip / Close buttons.
   - Verify local video playback, Media Player Settings Video Engine row, Quick Menu switcher, and Twin Window Video Player on both Mobile and TV.

---

## Risks & Mitigations
- **Risk:** `mpv_jni.cpp` changes require Android NDK build to succeed across all ABIs. → **Mitigation:** Keep JNI changes minimal (`onMpvEndFile(II)V` + `nativeProbeInit()Z`), verify with `assembleTvFossDebug` and `assembleMobileGoogleDebug`.
- **Risk:** `nativeProbeInit()` could interfere with an already-active `g_mpv` handle if called concurrently. → **Mitigation:** `nativeProbeInit()` uses a stack-local `mpv_handle*` completely separate from `g_mpv`, and is only ever called once when `mpv_device_support == UNKNOWN` before any `MpvVideoEngine` is created.
- **Risk:** Modifying `unregister()` in `NetworkHttpProxyServer` could break external players (VLC/MX) that rely on 7-day persistent revival. → **Mitigation:** External player links are never explicitly unregistered on close — they only expire via `evictIdleSession()`, which preserves `persistentSessions`. Only MPV's internal `unregisterCurrentProxySession()` calls `unregister()`.
- **Risk:** Devices previously hit by the transient `mpv_auto_disabled_on_device` bug could stay locked out if we blindly migrated that flag. → **Mitigation:** Use the fresh `mpv_device_support` key (`UNKNOWN = 0` on first run after update) so every device gets one clean, accurate native capability probe.
- **Risk:** Any modified English string in `strings.xml` leaves stale translations. → **Mitigation:** Avoid modifying existing English strings where possible; if any existing English key is modified, delete that key from all 18 `app/src/main/res/values-*/strings.xml` files per `.agents/AGENTS.md`.
