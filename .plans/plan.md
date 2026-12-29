# Implementation Plan: MPV Engine Reliability (False "Unavailable", Hidden Engine Option, Audio-Only Playback)

## Goals
Resolve all issues defined in `.plans/spec.md` and `error.txt`:
1. Eliminate false permanent MPV lockouts on Samsung S25 Ultra / Android 17 / One UI 9 by only persisting `MPV_SUPPORT_UNSUPPORTED` on true native library load errors (`UnsatisfiedLinkError` / missing ABI binary), never on transient `mpv_initialize` / probe failures.
2. Auto-heal previously locked-out installs by bumping `CURRENT_MPV_SUPPORT_VERSION` from `2` to `3` and auto-clearing cached unsupported markers when the app version or Android SDK level changes.
3. Always keep the Video Playback Engine option visible in Media & Player Settings (Mobile & Android TV) and in-player Quick Menu — displaying a dimmed/greyed state with a clear "MPV Pro unavailable on this device" subtitle and Toast feedback when genuinely unsupported, plus a "Re-test MPV Engine" recovery action.
4. Eliminate audio-only / black-video playback by defaulting `AUTO` renderer to `gpu` + OpenGL ES, adding a multi-step no-video watchdog (ignoring audio-only/album-art files) with progressive fallback (`mediacodec-copy` → `vo=gpu + opengl` → `hwdec=no` → per-file Standard Engine), and fixing stale `SurfaceHolder` detach races.

---

## Architecture Overview

```mermaid
flowchart TD
    A[Media Start / Engine Switch] --> B{MpvNativeBridge.ensureLoaded}
    B -- UnsatisfiedLinkError / JNI_ERR --> C[Persist MPV_SUPPORT_UNSUPPORTED + sdk/appVersion]
    B -- Transient Throwable --> D[Session-only fallback; allow retry; Log.e]
    B -- Loaded OK --> E[MpvVideoEngine.initialize]
    E -- rc < 0 --> D
    E -- OK --> F[Attach Surface + Set Renderer: AUTO -> gpu/opengl]
    F --> G[Load Media + Start No-Video Watchdog]
    G --> H{Real video track present?}
    H -- No / Audio-only / Album art --> I[Cancel No-Video Watchdog]
    H -- Yes --> J{vo-configured & video-params > 0 within 3s?}
    J -- Yes --> I
    J -- No --> K[Step 1: hwdec=mediacodec-copy]
    K -- Still no video --> L[Step 2: vo=gpu + gpu-api=opengl]
    L -- Still no video --> M[Step 3: hwdec=no Software]
    M -- Still no video --> N[Step 4: Per-file Standard Engine fallback - NEVER persists UNSUPPORTED]
```

### Key Architectural Decisions
- **Separate permanent ABI/link incompatibility from transient runtime failures:**
  - `MpvNativeBridge.ensureLoaded()` tracks `lastLoadFailureWasLinkError: Boolean`. Only when `UnsatisfiedLinkError` occurs (e.g. x86/x86_64 device without `libmpv.so`, or `JNI_OnLoad` returning `JNI_ERR`) is a device eligible to be marked `MPV_SUPPORT_UNSUPPORTED`.
  - Any other failure (`probeDeviceSupport()` returning `false` while libraries loaded, `mpv_create()` / `mpv_initialize()` returning `< 0`, or runtime playback errors) sets an in-memory session flag (`PlayerPreferencesManager.setMpvSessionFallback(true)`) or falls back for the current file only — never locking out the user permanently.
- **Auto-healing capability cache:**
  - Bump `CURRENT_MPV_SUPPORT_VERSION` from `2` to `3`.
  - Store `KEY_MPV_SUPPORT_SDK_INT` (`Build.VERSION.SDK_INT`) and `KEY_MPV_SUPPORT_APP_VERSION` (`BuildConfig.VERSION_CODE`) when writing `MPV_SUPPORT_UNSUPPORTED`. In `getMpvDeviceSupport()`, if either stored value differs from current runtime values (OS upgrade or app update), reset `MPV_SUPPORT_UNSUPPORTED` → `MPV_SUPPORT_UNKNOWN`.
  - Do NOT register these device-local capability cache keys in `SettingsBackupManager.kt` so restoring a backup from an x86 emulator/tablet never disables MPV on an ARM64 phone.
- **Audio-only / black-video protection:**
  - Change `MpvRendererMode.AUTO` default in `MpvVideoEngine.setRendererMode()` to `vo=gpu` + `gpu-api=opengl` (OpenGL ES) instead of `gpu-next` + `vulkan`, avoiding One UI 9 / Android 17 Vulkan/libplacebo black-screen driver regressions while still letting power users manually pick `gpu-next (Vulkan)` or `gpu-next (OpenGL)`.
  - Add a dedicated **No-Video Watchdog** (`scheduleNoVideoWatchdog`) triggered after `MPV_EVENT_FILE_LOADED` / `MPV_EVENT_PLAYBACK_RESTART` that inspects `track-list` JSON (excluding `albumart=true` / `image=true` tracks) and checks `vo-configured` + `video-params/w` + `video-params/h` after 3 seconds.
  - Guard `SurfaceHolder.Callback.surfaceDestroyed(h)` against stale holders (`if (this@MpvVideoEngine.surfaceView?.holder != h) return`) so orientation/layout surface swaps never wipe the active surface's `wid`.
- **Always-visible Engine UI (Mobile + Android TV):**
  - `cardVideoEngine` is always `View.VISIBLE`. When MPV is genuinely unsupported (`isMpvBlockedOnDevice()`), dim the card (`alpha = 0.5f`), keep it `focusable = true` and `clickable = true` (so TV D-pad users can focus it and get Toast feedback), and set `txtVideoEngineSubtitle` to `R.string.player_engine_mpv_unsupported`.
  - Add a "Re-test MPV Engine" row (`cardMpvRetest`) in both `activity_media_player_settings.xml` and `activity_media_player_settings_tv.xml` that appears when MPV is flagged unsupported or in session fallback, allowing one-tap re-probing with clear diagnostic Toast feedback.

---

## Files to Create
None — all changes modify existing files and unit tests (plus `Fix/fix_test_<N>.md` during `/implement`).

---

## Files to Modify

### 1. `app/src/main/cpp/mpv_jni.cpp` — Diagnostic logging in `nativeProbeInit`
- **What:** Log `mpv_create()` / `mpv_initialize()` failure return code and `mpv_error_string(rc)` via `__android_log_print(ANDROID_LOG_ERROR, "MpvJni", ...)` in `nativeProbeInit` (L260–L276), and log `JNI_OnLoad` lookup failures (L197–L246) so logcat always reveals the exact failure step.
- **Key details:** No JNI signature changes; returns `jint` or keeps `jboolean`? Keep `nativeProbeInit(): Boolean` JNI signature unchanged (or add `nativeProbeInitRc(): Int` if needed — keeping `nativeProbeInit(): Boolean` avoids breaking any JNI method table while logging the exact `rc` and `mpv_error_string(rc)` to logcat, or returning `jint` from a new `nativeProbeInitCode()` so Kotlin can surface the rc in `lastProbeError`). Returning `jint` (`0` = ok, negative = mpv error code, `-999` = `mpv_create()` null) from `nativeProbeInit()` or `nativeProbeInitCode()` is super clean because `MpvNativeBridge` can store `lastProbeError` for the Re-test Toast. Let's update `nativeProbeInit()` to return `jint` (matching `nativeInit(): Int` right below it) and update `MpvNativeBridge.kt` in the same step.

### 2. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvNativeBridge.kt` — Resilient loading, error capture, retry
- **What:**
  - Add `MPV_EVENT_VIDEO_RECONFIG = 18` constant (matching `<mpv/client.h>`).
  - Track `@Volatile var lastLoadFailureWasLinkError: Boolean = false` and `@Volatile var lastProbeError: String? = null`.
  - In `ensureLoaded()` (L53–L81):
    - Catch `UnsatisfiedLinkError` (sets `lastLoadFailureWasLinkError = true`, `loadAttempted = true`), `SecurityException`, and general `Throwable` (sets `lastLoadFailureWasLinkError = false`, leaves `loadAttempted = false` so transient failures can retry).
    - Log failures with `runCatching { android.util.Log.e("MpvNativeBridge", ...) }` (plain-JUnit safe).
  - Add `resetTransientLoadFailure()` to allow "Re-test MPV" in Settings to retry loading cleanly.
  - Update `probeDeviceSupport()` (L87–L99) to return a structured `ProbeResult` (or keep `probeDeviceSupport(): Boolean` and add `probeDeviceSupportDetailed(): ProbeResult` with `SUPPORTED`, `TRANSIENT_FAILURE`, `UNSUPPORTED_LINK_ERROR`, plus `reason: String?`) so callers know whether to persist `UNSUPPORTED` or only fall back for the session.
  - Add a pure-Kotlin helper `hasRealVideoTrack(trackListJson: String?): Boolean` (plain-JUnit safe, no `android.util.Log`) that returns `true` iff `track-list` JSON has a `"type":"video"` entry with `"albumart" != true` and `"image" != true`.

### 3. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt` — Auto-heal v3, SDK/appVersion stamp, session-only fallback
- **What:**
  - Bump `CURRENT_MPV_SUPPORT_VERSION = 3` (L421).
  - Add `private const val KEY_MPV_SUPPORT_SDK_INT = "mpv_support_sdk_int"` and `private const val KEY_MPV_SUPPORT_APP_VERSION = "mpv_support_app_version"`.
  - Add in-memory `@Volatile private var mpvSessionFallback: Boolean = false` with `isMpvSessionFallbackActive()` and `setMpvSessionFallback(Boolean)`.
  - In `getMpvDeviceSupport(context)` (L429–L443):
    - Overload `internal fun getMpvDeviceSupport(context: Context, currentSdkInt: Int, currentAppVersion: Int): Int` for plain-JUnit testing!
    - Auto-reset `MPV_SUPPORT_UNSUPPORTED` → `MPV_SUPPORT_UNKNOWN` when `version < CURRENT_MPV_SUPPORT_VERSION` OR `(storedSdk > 0 && storedSdk != currentSdkInt)` OR `(storedAppVer > 0 && storedAppVer != currentAppVersion)`.
  - In `setMpvDeviceSupport(context, supportState)` (L445–L462):
    - When `supportState == MPV_SUPPORT_UNSUPPORTED`, also persist `KEY_MPV_SUPPORT_SDK_INT` and `KEY_MPV_SUPPORT_APP_VERSION`.
    - When `supportState != MPV_SUPPORT_UNSUPPORTED`, clear `mpvSessionFallback = false`.
  - Add `resetMpvDeviceSupport(context: Context)` which sets `MPV_SUPPORT_UNKNOWN`, clears `KEY_MPV_AUTO_DISABLED_ON_DEVICE`, clears `mpvSessionFallback = false`, and resets `KEY_MPV_OPENGL_FALLBACK_REQUIRED = false`.
  - In `getEffectiveVideoEngineType(context, mpvAvailable)` (L482–L494):
    - Also return `VideoEngineType.STANDARD` when `mpvSessionFallback` is `true` (without overwriting the user's persisted `KEY_VIDEO_ENGINE_TYPE`).

### 4. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt` — No-video watchdog, OpenGL ES AUTO default, stale surface guard
- **What:**
  - Default `MpvRendererMode.AUTO` in `setRendererMode()` (L812–L841) to `"gpu" to "opengl"` (OpenGL ES) instead of `"gpu-next" to "vulkan"`. Explicit `GPU_NEXT_VULKAN` and `GPU_NEXT_OPENGL` modes continue to work when manually selected by the user.
  - Guard `SurfaceHolder.Callback.surfaceDestroyed(h)` (L427–L432) with `if (this@MpvVideoEngine.surfaceView?.holder !== h) return` so a stale surface teardown during orientation/layout changes never clears a newer surface's `wid`.
  - Observe `vo-configured` (`MPV_FORMAT_FLAG`) in `initialize()` (L341–L348) and handle `MPV_EVENT_VIDEO_RECONFIG` and `MPV_EVENT_PLAYBACK_RESTART` in `mpvListener.onEvent()` (L143–L170).
  - Add No-Video Watchdog (`noVideoWatchdogRunnable`, `noVideoRecoveryStage: Int` reset on every `loadMedia()`):
    - Scheduled (3,000 ms delay) on `MPV_EVENT_FILE_LOADED` and `MPV_EVENT_PLAYBACK_RESTART`.
    - Cancelled immediately when `video-params/w > 0 && video-params/h > 0 && voConfigured`.
    - When timer fires: query `track-list` JSON via `MpvNativeBridge.hasRealVideoTrack(json)`. If `false` (audio-only / album art), cancel and return.
    - If `true` and still no video (`!voConfigured || videoW <= 0 || videoH <= 0`):
      - Stage 0 → 1: If `hwdec` is zero-copy `mediacodec`, switch to `mediacodec-copy`, re-schedule watchdog (3s).
      - Stage 1 → 2: If renderer is not `gpu` + `opengl`, downgrade to `vo=gpu`, `gpu-api=opengl`, `opengl-es=yes`, re-schedule watchdog (3s).
      - Stage 2 → 3: Switch to software decode (`hwdec=no`) via `trySoftwareDecodeFallbackOrTrigger("MPV no video output detected")`.
      - Stage 3 → 4: Fall back to Standard Engine for this file only via `triggerFallbackOnce("MPV no video output after recovery ladder")` (`lastFallbackIndicatesDeviceUnsupported` stays `false`).
  - Broaden `onLog()` renderer error patterns (L234–L244) to also match `"no video output"`, `"could not initialize video"`, `"error opening/initializing the selected video_out"`.
  - Cancel `noVideoWatchdogRunnable` in `cancelStartupWatchdog()`, `stopPlayback()`, and `release()`.

### 5. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TwinWindowPlayerFragment.kt` — Stop persisting UNSUPPORTED on transient failures
- **What:**
  - `UFMPlayerActivity.kt` L4485–L4505 (auto start): Use `MpvNativeBridge.probeDeviceSupportDetailed()`.
    - `SUPPORTED` → set `MPV_SUPPORT_SUPPORTED` and activate MPV.
    - `UNSUPPORTED_LINK_ERROR` → persist `MPV_SUPPORT_UNSUPPORTED` and activate Standard.
    - `TRANSIENT_FAILURE` → set `PlayerPreferencesManager.setMpvSessionFallback(true)` (do NOT persist `MPV_SUPPORT_UNSUPPORTED`), log reason, and activate Standard for this session.
  - `UFMPlayerActivity.kt` L4650–L4680 (`switchVideoEngineMidPlayback`): Same distinction; show diagnostic Toast reason on transient failure without permanently locking out MPV.
  - `UFMPlayerActivity.kt` L4827–L4862 (`onEngineFallbackRequired`): Only persist `MPV_SUPPORT_UNSUPPORTED` if `MpvNativeBridge.lastLoadFailureWasLinkError` (or `!MpvNativeBridge.isAvailable() && MpvNativeBridge.lastLoadFailureWasLinkError`). Otherwise fall back for this file only.
  - `UFMPlayerActivity.kt` where `PlayerQuickMenuDialog` is configured: pass `isMpvAvailable` accurately and allow showing the disabled state in the Quick Menu.
  - `TwinWindowPlayerFragment.kt` L615–L640: Mirror the exact same `lastLoadFailureWasLinkError` check before persisting `MPV_SUPPORT_UNSUPPORTED`.

### 6. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/MediaPlayerSettingsActivity.kt`, `res/layout/activity_media_player_settings.xml`, `res/layout/activity_media_player_settings_tv.xml` — Always-visible Engine card + Re-test MPV action
- **What:**
  - `MediaPlayerSettingsActivity.kt`:
    - `updateVideoEngineSubtitle()` (L608–L633):
      - **Always** keep `cardVideoEngine` `View.VISIBLE` (remove `if (mpvUnsupported) View.GONE else View.VISIBLE`).
      - When `mpvUnsupported`: set `cardVideoEngine.alpha = 0.5f`, keep `cardVideoEngine.isFocusable = true` and `cardVideoEngine.isClickable = true`, set `txtVideoEngineSubtitle?.text = getString(R.string.player_engine_mpv_unsupported)`. Do NOT return early before setting text.
      - When `!mpvUnsupported`: set `cardVideoEngine.alpha = 1.0f` and display the active engine name (or if `isMpvSessionFallbackActive()`, append/show Standard Engine with session fallback note).
      - Keep MPV-only sub-cards (`cardVideoDecoder`, `cardVideoRenderer`, `cardMpvQualityProfile`, `cardMpvInterpolation`, `cardMpvConfEditor`) `View.GONE` when `!showMpvOptions`.
      - Show `cardMpvRetest` (and `dividerMpvRetest`) whenever `mpvUnsupported || PlayerPreferencesManager.isMpvSessionFallbackActive()`.
    - `cardVideoEngine` click listener (L263–L305):
      - When `isMpvBlockedOnDevice()`: show Toast `getString(R.string.player_engine_mpv_unsupported)` instead of silent `return`.
      - When probing on user tap: use `probeDeviceSupportDetailed()`. Persist `MPV_SUPPORT_UNSUPPORTED` ONLY on `UNSUPPORTED_LINK_ERROR`; on `TRANSIENT_FAILURE`, show Toast with reason and keep MPV re-tryable.
    - Add `cardMpvRetest` click listener: calls `PlayerPreferencesManager.resetMpvDeviceSupport(this)` + `MpvNativeBridge.resetTransientLoadFailure()`, probes on `Dispatchers.IO`, and shows a Toast indicating whether MPV Pro is now available or the exact reason it failed.
    - Register `cardMpvRetest` in `applySettingsCardIcons()` (reusing existing `ic_player_engine` / `ic_refresh` — no new icon resource needed).
    - Verify `setupTvFocusForGroups()` automatically wires `setupTvCardFocus(row)` for `cardVideoEngine` and `cardMpvRetest` (both are direct focusable children of `cardGroupMediaPlayback`), preserving Colorblind Palette yellow focus + dark text on focus and frosted glass + readable white/secondary text when unfocused.
  - `res/layout/activity_media_player_settings.xml` & `res/layout/activity_media_player_settings_tv.xml`:
    - Add `dividerMpvRetest` and `cardMpvRetest` directly below `cardVideoEngine` matching exact Mobile (`bg_btn_icon_frosted`, `mobile_card_text_primary`, `mobile_text_secondary`) and TV (`tv_icon_tint`, `tv_text_primary`, `tv_text_secondary`, `focusable="true"`, transparent bg) conventions.

### 7. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerQuickMenuDialog.kt` & `onboarding/OnboardingMediaPlayerActivity.kt` — Consistent disabled state
- **What:**
  - `PlayerQuickMenuDialog.kt` (L60–L74): Always render the Playback Engine section header. When `!isMpvAvailable`, show the MPV Pro chip visually dimmed and tapping it shows `player_engine_mpv_unsupported` Toast instead of hiding the section.
  - `OnboardingMediaPlayerActivity.kt` (L45–L118): When `PlayerPreferencesManager.isMpvPermanentlyUnsupported(this) && !MpvNativeBridge.isAvailable()`, dim `cardMpv` (`alpha = 0.5f`) and on click show `player_engine_mpv_unsupported` Toast rather than selecting an unavailable engine.

### 8. `app/src/main/res/values/strings.xml` — New strings (no existing keys modified)
- **What:** Add new string keys only (so no translation deletions are required per the String Updates & Translation Cleanup Rule):
  - `player_engine_mpv_unsupported`: `"Standard Engine — MPV Pro unavailable on this device"`
  - `player_mpv_retest_title`: `"Re-test MPV Pro Engine"`
  - `player_mpv_retest_desc`: `"Clear compatibility cache and re-check MPV support"`
  - `player_mpv_retest_success`: `"MPV Pro Engine is available and ready"`
  - `player_mpv_retest_failed`: `"MPV Pro Engine check failed: %1$s"`
  - `player_mpv_transient_fallback`: `"MPV Pro Engine could not initialize (%1$s) — using Standard Engine for this session"`

### 9. Unit Tests & Documentation
- `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManagerEngineTest.kt`:
  - Test v2 → v3 auto-heal of `MPV_SUPPORT_UNSUPPORTED`.
  - Test SDK_INT change and app versionCode change auto-heal `MPV_SUPPORT_UNSUPPORTED`.
  - Test session-only fallback returns `STANDARD` without mutating persisted `KEY_VIDEO_ENGINE_TYPE` or `MPV_SUPPORT_UNSUPPORTED`.
  - Test `resetMpvDeviceSupport()` clears both persisted unsupported and session fallback.
- `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/MpvRxPlayerUnitTests.kt`:
  - Test `MpvNativeBridge.hasRealVideoTrack()` on normal video, audio-only, MP3 with embedded albumart/image, malformed JSON, and null.
- `CHANGELOG.md`: Single batched entry under current top version header (no version bump).

---

## Data Model
- New `MpvNativeBridge.ProbeStatus` enum: `SUPPORTED`, `TRANSIENT_FAILURE`, `UNSUPPORTED_LINK_ERROR`
- New `MpvNativeBridge.ProbeResult(val status: ProbeStatus, val reason: String? = null)`
- New SharedPreferences keys in `PlayerPreferencesManager` (device-local cache, excluded from `SettingsBackupManager`):
  - `mpv_support_sdk_int` (`Int`)
  - `mpv_support_app_version` (`Int`)
- Constant bump: `CURRENT_MPV_SUPPORT_VERSION = 3` (was `2`).

---

## Dependencies
No new third-party dependencies. No R8/ProGuard changes required (existing `proguard-rules.pro` L412–L422 already keeps all 4 JNI callbacks and `native <methods>`).

---

## Test Plan
1. **Unit tests (plain JUnit):**
   - `.\gradlew.bat :app:testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManagerEngineTest" --tests "za.kilowatch.ultimatefilemanager.viewer.MpvRxPlayerUnitTests"`
2. **Build verification:**
   - `.\gradlew.bat :app:assembleMobileGoogleDebug :app:assembleTvGoogleDebug`
3. **Manual verification checklist (recorded in `Fix/fix_test_<N>.md` during `/implement`):**
   - Samsung S25 Ultra / Android 17: upgrade over locked-out install → MPV automatically healed and available; engine card always visible in Media & Player Settings.
   - Unsupported ABI (e.g. x86 emulator): engine card remains visible, greyed out with `"Standard Engine — MPV Pro unavailable on this device"`, Toast on tap, and Re-test MPV row works.
   - Android TV D-pad: focus lands on greyed engine card with yellow highlight + dark text, unfocused shows readable white/secondary text on frosted glass (including Colorblind Palette).
   - Video clips that previously played audio-only: now render video immediately via `gpu` + OpenGL ES, or auto-recover within 3–6s via the no-video watchdog ladder.
   - Audio-only / MP3 with album art: plays cleanly without false no-video watchdog triggers.

---

## Risks & Mitigations
- **Risk:** Plain-JUnit tests crash if `android.util.Log` is called directly in `MpvNativeBridge` or `PlayerPreferencesManager`.
  - **Mitigation:** Wrap `android.util.Log` calls in `MpvNativeBridge` with `runCatching { ... }` and keep `hasRealVideoTrack()` / `PlayerPreferencesManager` pure logic free of `android.util.Log`.
- **Risk:** No-video watchdog falsely triggers on audio-only files or MP3s with embedded cover art.
  - **Mitigation:** Explicitly inspect `track-list` JSON and only arm recovery when a video track exists with `albumart != true` and `image != true`.
- **Risk:** Switching `AUTO` renderer to `gpu` + OpenGL ES could reduce performance for users who explicitly want `gpu-next` + Vulkan.
  - **Mitigation:** `gpu-next (Vulkan)` and `gpu-next (OpenGL)` remain selectable in Media & Player Settings and Quick Menu; only `AUTO` defaults to the safer `gpu` + OpenGL ES path.
- **Risk:** Changing `nativeProbeInit` JNI return type from `jboolean` (`Z`) to `jint` (`I`) requires C++ rebuild.
  - **Mitigation:** Update `mpv_jni.cpp` and `MpvNativeBridge.kt` together and verify with `:app:assembleMobileGoogleDebug` (which compiles CMake/NDK `mpv_jni`).
