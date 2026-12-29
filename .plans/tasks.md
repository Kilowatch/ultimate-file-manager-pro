# Task List: MPV Engine Reliability (False "Unavailable", Hidden Engine Option, Audio-Only Playback)

## Setup
- [x] [T001] [P] Add new English string keys (`player_engine_mpv_unsupported`, `player_mpv_retest_title`, `player_mpv_retest_desc`, `player_mpv_retest_success`, `player_mpv_retest_failed`, `player_mpv_transient_fallback`) to `app/src/main/res/values/strings.xml` (no existing keys modified) — unblocks Settings/Player UI and parallel translation sync
- [x] [T002] [P] Run `python -u translate_strings.py verify` to sync translations (launch immediately after `strings.xml` is updated, in parallel with remaining tasks)

## Foundation
- [x] [T003] [P] Update `app/src/main/cpp/mpv_jni.cpp` — log `JNI_OnLoad` lookup failures and change `nativeProbeInit` to return `jint` (`0` = ok, negative = mpv rc, `-999` = `mpv_create()` null) with `__android_log_print` of `rc` and `mpv_error_string(rc)`
- [x] [T004] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvNativeBridge.kt` — add `MPV_EVENT_VIDEO_RECONFIG = 18`, `ProbeStatus`/`ProbeResult`, resilient `ensureLoaded()` catching `Throwable` with JUnit-safe logging and retry on non-link errors, `resetTransientLoadFailure()`, `probeDeviceSupportDetailed()`, and plain-JUnit-safe `hasRealVideoTrack(trackListJson)`
- [x] [T005] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt` — bump `CURRENT_MPV_SUPPORT_VERSION = 3`, persist `mpv_support_sdk_int` + `mpv_support_app_version` with auto-heal on OS/app upgrade, add in-memory session-only fallback (`isMpvSessionFallbackActive` / `setMpvSessionFallback`), and add `resetMpvDeviceSupport(context)`

## Feature Implementation

### Track A — Player Runtime & Video Pipeline
> **Owned files:** `MpvVideoEngine.kt`, `UFMPlayerActivity.kt`, `TwinWindowPlayerFragment.kt`
- [x] [T006] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt` — default `MpvRendererMode.AUTO` to `gpu` + OpenGL ES; guard `surfaceDestroyed(h)` against stale `SurfaceHolder`; observe `vo-configured` and handle `MPV_EVENT_VIDEO_RECONFIG` / `MPV_EVENT_PLAYBACK_RESTART`; add 3s no-video watchdog (ignoring audio-only/album-art tracks; silent recovery for `mediacodec-copy` and `gpu/opengl`, pill/Toast only for Software or Standard fallback); broaden `onLog` renderer error patterns
- [x] [T007] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` — use `probeDeviceSupportDetailed()` and `MpvNativeBridge.lastLoadFailureWasLinkError` at L4485–L4505, L4650–L4680, and L4827–L4862 so only true link/ABI errors persist `MPV_SUPPORT_UNSUPPORTED`, while transient failures use session-only fallback with diagnostic Toast
- [x] [T008] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TwinWindowPlayerFragment.kt` — mirror `MpvNativeBridge.lastLoadFailureWasLinkError` guard at L615–L640 before persisting `MPV_SUPPORT_UNSUPPORTED`

### Track B — Settings UI (Mobile & Android TV), Quick Menu & Onboarding
> **Owned files:** `activity_media_player_settings.xml`, `activity_media_player_settings_tv.xml`, `MediaPlayerSettingsActivity.kt`, `PlayerQuickMenuDialog.kt`, `OnboardingMediaPlayerActivity.kt`
- [x] [T009] Update `app/src/main/res/layout/activity_media_player_settings.xml` and `app/src/main/res/layout/activity_media_player_settings_tv.xml` — add `dividerMpvRetest` and `cardMpvRetest` below `cardVideoEngine` matching Mobile frosted-icon and TV focusable row conventions (Colorblind Palette yellow focus + dark text; frosted glass + readable white/secondary text unfocused)
- [x] [T010] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/MediaPlayerSettingsActivity.kt` — always keep `cardVideoEngine` `View.VISIBLE` (dimmed `alpha = 0.5f`, focusable/clickable, subtitle `player_engine_mpv_unsupported`, Toast on click when blocked); wire `cardMpvRetest` (visible only when unsupported or in session fallback) to reset cache, re-probe on `Dispatchers.IO`, and show result Toast; register `cardMpvRetest` in `applySettingsCardIcons()`
- [x] [T011] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerQuickMenuDialog.kt` and `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingMediaPlayerActivity.kt` — always keep MPV option visible (dimmed/disabled with `player_engine_mpv_unsupported` Toast on tap when unsupported on device)

### Track C — Unit Tests
> **Owned files:** `PlayerPreferencesManagerEngineTest.kt`, `MpvRxPlayerUnitTests.kt`
- [x] [T012] Update `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManagerEngineTest.kt` and `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/MpvRxPlayerUnitTests.kt` — add regression tests for v2→v3 auto-heal, SDK/appVersion auto-heal, session-only fallback, `resetMpvDeviceSupport()`, and `MpvNativeBridge.hasRealVideoTrack()` (including audio-only and album-art MP3 cases)

## Code Review
- [x] [T013] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval)

## Polish & Testing
- [x] [T014] Run unit tests (`.\gradlew.bat :app:testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManagerEngineTest" --tests "za.kilowatch.ultimatefilemanager.viewer.MpvRxPlayerUnitTests"`) and verify all pass
- [x] [T015] Verify build with `.\gradlew.bat :app:assembleMobileGoogleDebug` and confirm `T002` translation sync completed cleanly
- [x] [T016] Update `CHANGELOG.md` with a single batched entry under the current top version header (no version bump) and write numbered re-test guide `Fix/fix_test_<N>.md`
- [x] [T017] Stage all feature changes (excluding unrelated dirty submodules) and make a git commit
- [ ] [T018] Run `/reddit` (producing `.plans/reddit-post.md`) — pre-approved; do not pause for approval
