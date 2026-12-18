# Task List: MPV Pro Engine Cross-Device Reliability & Modern Rendering

## Setup (Native Build & Binary Verification)
- [x] [T001] [P] Update `scripts/build_ffmpeg.sh` to target Android API 26, enable `--enable-jni` and `--enable-mediacodec`, add MediaCodec decoders (`h264_mediacodec`, `hevc_mediacodec`, `vp8_mediacodec`, `vp9_mediacodec`, `av1_mediacodec`, `mpeg4_mediacodec`, `mpeg2_mediacodec`) and Annex-B BSFs (`h264_mp4toannexb`, `hevc_mp4toannexb`), and pass `--extra-ldflags="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"` — blocking root-cause fix for MediaCodec hardware decoding across all devices.
- [x] [T002] [P] Update `scripts/build_mpv_android.sh` to build static `shaderc` (Apache-2.0) and configure `libplacebo` with `-Dopengl=enabled -Dvulkan=enabled -Dshaderc=enabled` on both `arm64-v8a` and `armeabi-v7a` — enables `gpu-next` + Vulkan + Anime4K/GLSL shader compilation.
- [x] [T003] [P] Run `scripts/build_ffmpeg.sh` and `scripts/build_mpv_android.sh` in WSL2/Linux to regenerate `.so` binaries in `app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/`, and verify via `llvm-readelf -lW` (`0x4000` 16 KB `LOAD` alignment on `arm64-v8a`) and `llvm-nm` (`h264_mediacodec`, `hevc_mediacodec`, `av_jni_set_java_vm`, `JNI_OnLoad`).

## Foundation (Data Model, Preferences, & Backup)
- [x] [T004] Add `MpvRendererMode` enum (`AUTO`, `GPU_NEXT_VULKAN`, `GPU_NEXT_OPENGL`, `GPU_OPENGL`) to `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/VideoPlaybackEngine.kt`.
- [x] [T005] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt` to add `KEY_MPV_RENDERER_MODE` (`getMpvRendererMode` / `setMpvRendererMode`), add `KEY_MPV_SUPPORT_VERSION` (`v2`) auto-migration to clear stale v2.3.3 `MPV_SUPPORT_UNSUPPORTED` lockouts on upgrade, and restrict `MPV_SUPPORT_UNSUPPORTED` strictly to missing native libraries.
- [x] [T006] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` so `KEY_MPV_RENDERER_MODE` is backed up/restored cleanly and `KEY_MPV_SUPPORT_VERSION` is not overwritten by stale cross-device backups.

## Feature Implementation (Engine Resilience, Renderer Selection, & UI)
- [x] [T007] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt` to:
  - Remove the `vd/warn` (`Unsupported hwdec: mediacodec` / `mediacodec-copy`) permanent-device-ban trigger.
  - Implement `setRendererMode(mode: MpvRendererMode, hasVulkanHardware: Boolean)` with `opengl-es=yes` applied only for OpenGL ES.
  - Auto-downgrade session renderer from `gpu-next`/Vulkan to `vo=gpu` + `gpu-api=opengl` on `vo`/`vulkan`/`libplacebo` fatal init errors before falling back to Standard.
  - Extend startup watchdog to 20s when network buffering (`paused-for-cache` / `demuxer-cache-duration` / network share) is active while keeping 6s for local files.
  - Surface a user-visible callback/reason when downgrading to `SW` decoding or `Standard` engine for the current stream.
- [x] [T008] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` to pass `MpvRendererMode` and Vulkan hardware capability (`PackageManager.FEATURE_VULKAN_HARDWARE_VERSION`) to `MpvVideoEngine`, stop persisting `MPV_SUPPORT_UNSUPPORTED` on per-stream errors in `onEngineFallbackRequired`, wire Quick Menu renderer switching (persisting globally and reloading current video at the same position/speed/play state), and show a brief status pill/toast when auto-downgrading to `SW` or `Standard`.
- [x] [T009] Add new English string resources in `app/src/main/res/values/strings.xml` for Video Renderer settings and fallback status messages (`player_renderer_mode_title`, `player_renderer_auto`, `player_renderer_gpu_next_vulkan`, `player_renderer_gpu_next_opengl`, `player_renderer_gpu_opengl`, and SW/Standard fallback toast strings).
- [x] [T010] Add `cardVideoRenderer` and `txtVideoRendererSubtitle` to `app/src/main/res/layout/activity_media_player_settings.xml` and `app/src/main/res/layout/activity_media_player_settings_tv.xml` (matching TV D-pad focus highlight and unfocused frosted-glass readability standards), and check all flavour source sets (`app/src/*/res/`, especially `app/src/foss/res/`) for any layout overrides.
- [x] [T011] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/MediaPlayerSettingsActivity.kt` to wire `cardVideoRenderer` visibility and mode cycling, and ensure `cardVideoEngine` / `cardVideoDecoder` / `cardVideoRenderer` remain accessible whenever `MpvNativeBridge.isAvailable()` is `true`.
- [x] [T012] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerQuickMenuDialog.kt` to add Video Renderer selector chips when `activeEngine == VideoEngineType.MPV_PRO` (compliant with Mobile and TV focus/selected/unfocused states).

## Polish & Testing
- [x] [T013] Update and add unit tests in `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManagerTest.kt` and `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/MpvRxPlayerUnitTests.kt` covering `MpvRendererMode`, v2.3.3 `MPV_SUPPORT_UNSUPPORTED` auto-heal migration, and per-stream fallback without permanent device ban; verify tests fail on the old behavior before confirming green pass.
- [x] [T014] Run unit tests via `./gradlew testMobileGoogleDebugUnitTest` and `./gradlew testTvGoogleDebugUnitTest`.
- [x] [T015] Build each variant one by one (`./gradlew assembleMobileGoogleDebug`, `./gradlew assembleTvGoogleDebug`, `./gradlew assembleMobileFossDebug`) and verify zero compilation/packaging errors.
- [x] [T016] Update `CHANGELOG.md` with a single batched entry under the current top version header (no version bump).
- [x] [T017] Run `python -u translate_strings.py verify` to sync translations for all new English strings.
