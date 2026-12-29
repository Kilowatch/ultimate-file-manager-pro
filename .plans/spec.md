# Specification: MPV Engine Reliability (False "Unavailable", Hidden Engine Option, Audio-Only Playback)

## Overview
Users report (error.txt + own observation) that (1) on Samsung S25 Ultra / Android 17 / One UI 9 the MPV engine is auto-disabled again with a false "unavailable on device" message, and the MPV option vanishes from Media & Player Settings; (2) some clips play audio with no video. Audits (code-inferred, not device-reproduced) trace these to a sticky UNSUPPORTED flag set from one failed probe, a hide-when-unsupported settings card, and a missing no-video watchdog with a Vulkan-first renderer default.

## Platform & Flavour Scope
- **Platforms:** Mobile and Android TV
- **Store Flavours:** All (Google / Amazon / FOSS). MPV libs ship only for arm64-v8a and armeabi-v7a; x86/x86_64 legitimately unsupported.
- **Browser Modes:** N/A (player: standalone UFMPlayerActivity and Twin Window player fragment)

## User Stories
- As a user on a capable device, I want MPV never permanently disabled by one transient failure.
- As a user, I want the MPV engine option always visible in Settings, greyed with a reason if unsupported.
- As a user, I want every clip to show video, or automatically fall back so it never plays audio-only.

## Functional Requirements
- FR-01: A failed probe / non-load-error fallback must NOT persist UNSUPPORTED; use a session-only flag. Persist only when library load itself fails (UnsatisfiedLinkError / JNI_ERR).
- FR-02: Bump `CURRENT_MPV_SUPPORT_VERSION` to 3 to heal installs already flagged; also clear the marker on app update / OS SDK change.
- FR-03: `ensureLoaded()` catches Throwable, logs `lastLoadError` via Log.e, and allows retry for non-UnsatisfiedLinkError failures. `nativeProbeInit` logs mpv_initialize rc; rc<0 = "unknown".
- FR-04: Add a "Re-test MPV" action in Media & Player Settings that clears the flag and re-probes; toast shows real reason.
- FR-05: Engine card always VISIBLE. When unsupported: disabled/dimmed with subtitle "MPV Pro unavailable on this device"; click shows toast; no early return before subtitle is set. MPV-only sub-rows may stay hidden.
- FR-06: Onboarding MPV card dimmed/disabled with note when permanently unsupported.
- FR-07: Add no-video watchdog after PLAYBACK_RESTART/file-loaded: if file has video track and `vo-configured`/`video-params/w` unset within ~3s, fall back in order: hwdec=mediacodec-copy -> vo=gpu + gpu-api=opengl -> hwdec=no -> Standard engine for that file only (never sets UNSUPPORTED).
- FR-08: AUTO renderer defaults to gpu + OpenGL ES (skip gpu-next/Vulkan) until proven; handle MPV_EVENT_VIDEO_RECONFIG; broaden "no video output" log patterns.
- FR-09: Verify surface attach/detach ordering on rotation/lifecycle (stale `nativeDetachSurface` must not clear a newer wid).
- FR-10: Twin Window path mirrors all of the above.

## Non-Functional Requirements
- NFR-01: No blanket R8 keep rules; existing JNI callback keeps remain.
- NFR-02: Android TV: focused = yellow highlight + dark text (Colorblind Palette aware); unfocused = frosted glass + bright white text; disabled/dimmed card remains readable and focusable for info; selected/checked visible when unfocused.
- NFR-03: New string key only (no translation deletion). If any existing English string is modified, delete that key from all values-*/strings.xml.

## Edge Cases & Error States
- Real missing/unloadable libmpv (x86 devices) -> persist unsupported, show greyed card.
- Probe racing an active mpv context (Twin Window two panes).
- Clips with codecs outside hwdec-codecs; silent mediacodec zero-copy failures; HEVC 10-bit / Dolby Vision.
- Audio advances position so existing 0:00 stall watchdog never fires.

## Out of Scope
- Rebuilding libmpv/FFmpeg; 16KB alignment, packaging, R8 and SONAME (audited clean).

## Success Criteria
- [ ] S25 Ultra / Android 17 keeps MPV enabled; no persisted UNSUPPORTED from a probe failure.
- [ ] MPV card always visible on mobile and TV; greyed with reason when unsupported.
- [ ] Previously audio-only clips show video or auto-fall back within ~3-6s.
- [ ] Unit tests (PlayerPreferencesManagerEngineTest) updated; mobile debug build passes; CHANGELOG.md updated, no version bump.

## Technical Audit Findings & Exact Fix Blueprint (Per Track)
> Root causes inferred from code; not device-reproduced. Key history: 4349b013 (Android17-Fix) introduced probe + sticky flag; d67efc20/ec6b0084 introduced the card hiding; f1de39c3 only swapped MaterialSwitch types (verify TV layout `switchMpvInterpolation` type matches).

### Setup & Foundation (Shared prefs, native bridge, strings)
- `settings/PlayerPreferencesManager.kt` L418-421 (consts; CURRENT_MPV_SUPPORT_VERSION=2 -> 3), L429-443 (version heal), L445-462 `setMpvDeviceSupport` (forces STANDARD + auto-disabled flag), L464 `isMpvPermanentlyUnsupported`, L478-494 `getEffectiveVideoEngineType`, L503-508 `setVideoEngineType` clamp -> add session-only unsupported flag; stamp versionCode + SDK_INT.
- `viewer/engine/MpvNativeBridge.kt` L53-87 `ensureLoaded` (catch Throwable, log lastLoadError, retry), L87-106 `probeDeviceSupport` (log rc; unknown != unsupported).
- `app/src/main/cpp/mpv_jni.cpp` L260-276 `nativeProbeInit` (log rc/error text).
- `res/values/strings.xml` ~L7276: add `player_engine_mpv_unsupported`, `player_mpv_retest*` (new keys).

### Track A — Player runtime / video pipeline
- **Owned files:** `viewer/engine/MpvVideoEngine.kt`, `viewer/UFMPlayerActivity.kt`, `viewer/TwinWindowPlayerFragment.kt`
- MpvVideoEngine L355-379 baseline opts, L238-285 log downgrade, L398-461 surface callbacks, L476-530 watchdog, L660-700 handleEndFile, L802-830 hwdec/renderer -> add no-video watchdog + fallback ladder; default AUTO to gpu/OpenGL; VIDEO_RECONFIG; check wid detach ordering.
- UFMPlayerActivity L4485-4505, L4650-4680, L4827-4862 and TwinWindowPlayerFragment L615-640: stop persisting UNSUPPORTED on probe/fallback unless load error; use real reason in toast.

### Track B — Settings UI (Mobile + TV)
- **Owned files:** `settings/MediaPlayerSettingsActivity.kt`, `res/layout/activity_media_player_settings.xml`, `res/layout/activity_media_player_settings_tv.xml`, `onboarding/OnboardingMediaPlayerActivity.kt` (+ onboarding layouts)
- L605-625 `isMpvBlockedOnDevice` / `updateVideoEngineSubtitle` (L612 GONE + early return) -> always VISIBLE, dim, set subtitle; L263-305 click listener silent return -> toast; add Re-test MPV row; keep TV focus helper colors (no hardcoded greys).
- Verify TV `switchMpvInterpolation` XML type vs MaterialSwitch.

### Track C — Tests, docs
- **Owned files:** `app/src/test/.../PlayerPreferencesManagerEngineTest.kt`, `CHANGELOG.md`, `Fix/fix_test_<N>.md`
- Update/add tests for session-only unsupported, version heal; CHANGELOG entry (no bump).
