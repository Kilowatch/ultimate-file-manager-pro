# Code Review & Security Audit: MPV Engine Reliability

## Summary
- **Critical:** 0
- **Major:** 7 (all fixed)
- **Minor:** 7 (all fixed)
- **Suggestions:** 3 (all fixed)

## Major Findings & Resolutions
1. **No-video watchdog firing during `paused-for-cache` or paused playback** (`MpvVideoEngine.kt`) — Fixed: check `paused-for-cache` and `pause` before advancing `noVideoRecoveryStage`, and re-arm watchdog on unpause/unbuffer.
2. **No-video watchdog Stage 1 no-op when `hasActiveShaders` or stalled decoder** (`MpvVideoEngine.kt`) — Fixed: skip Stage 1 if `hasActiveShaders` or `hwdec == "mediacodec-copy"`, and issue `seek 0 relative+exact` after switching `hwdec` to flush/reinit the decoder.
3. **Auto-heal in `PlayerPreferencesManager.getMpvDeviceSupport` left `KEY_VIDEO_ENGINE_TYPE = "standard"` behind** (`PlayerPreferencesManager.kt`) — Fixed: when `KEY_MPV_AUTO_DISABLED_ON_DEVICE` was true, remove `KEY_VIDEO_ENGINE_TYPE` during auto-heal so healed users return to MPV Pro while preserving explicit manual Standard choices.
4. **Main-thread `MpvNativeBridge.isAvailable()` in UI screens + inconsistency with `PlayerPreferencesManager`** (`MediaPlayerSettingsActivity.kt`, `OnboardingMediaPlayerActivity.kt`, `UFMPlayerActivity.kt`) — Fixed: unified UI-thread check to `PlayerPreferencesManager.isMpvPermanentlyUnsupported(context)`.
5. **`OnboardingMediaPlayerActivity` overwriting persisted `MPV_PRO` during `isReconfigureMode` when `mpvSessionFallback` is active** (`OnboardingMediaPlayerActivity.kt`, `PlayerPreferencesManager.kt`) — Fixed: added `getPersistedVideoEngineType(context)` ignoring transient session fallback.
6. **`UFMPlayerActivity.switchVideoEngineMidPlayback` skipping probe when `mpvSessionFallback` is active** (`UFMPlayerActivity.kt`) — Fixed: probe when `!isMpvVerifiedSupported || isMpvSessionFallbackActive()`.
7. **Dimming entire focusable TV containers reduced yellow focus fill & Colorblind Palette contrast** (`MediaPlayerSettingsActivity.kt`, `OnboardingMediaPlayerActivity.kt`, `PlayerQuickMenuDialog.kt`) — Fixed: keep container `alpha = 1.0f` on focus gain and restore dimmed alpha (`0.5f`/`0.45f`) only when unfocused.

## Minor Findings & Resolutions
1. `MpvNativeBridge.probeDeviceSupportDetailed()` now sets `loaded = false` and `loadAttempted = true` under `synchronized(this)` if `nativeProbeInit()` throws `UnsatisfiedLinkError`.
2. `MpvVideoEngine.surfaceCreated()` re-arms `scheduleNoVideoWatchdog` if a file is loaded without VO/video dimensions yet.
3. Simplified redundant `forceOpenGl` / `deviceHasVulkan` branch in `MpvVideoEngine.setRendererMode()`.
4. `PlayerPreferencesManager.getEffectiveVideoEngineType(context)` checks `isMpvPermanentlyUnsupported || mpvSessionFallback` before invoking `MpvNativeBridge.isAvailable()`.
5. `MediaPlayerSettingsActivity` disables both `cardVideoEngine` and `cardMpvRetest` during probing and moves TV focus to `cardVideoEngine` when `cardMpvRetest` hides after a successful re-test.
6. `TwinWindowPlayerFragment` persists `MPV_SUPPORT_UNSUPPORTED` in `if (!engine.initialize(callback))` when `MpvNativeBridge.lastLoadFailureWasLinkError` is true.
7. Added `MpvNativeBridge.sanitizeReasonForUi(reason)` so raw APK/dlopen filesystem paths are kept in Logcat while user-facing Toasts show concise sanitized diagnostics.

## Suggestions Applied
1. Set `android:contentDescription="@null"` on the decorative `cardMpvRetest` leading `ImageView` in both Mobile and TV layouts.
2. Updated `MediaPlayerSettingsActivity` engine subtitle to clarify when Standard Engine is active due to session fallback.
3. Added unit tests in `PlayerPreferencesManagerEngineTest` verifying auto-heal restores `VideoEngineType.MPV_PRO` and `getPersistedVideoEngineType` ignores transient session fallback.

## Security Check
- Passed: JNI types & GlobalRef cleanup verified, R8 surgical keep rules verified, plain-JUnit safety verified, no credentials or user media paths logged, internal APK paths stripped from user Toasts.
