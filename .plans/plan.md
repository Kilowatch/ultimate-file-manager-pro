# Implementation Plan: MPV Pro Engine Cross-Device Reliability & Modern Rendering

## Goals
- Restore functional hardware-accelerated playback (`HW` zero-copy `mediacodec` and `HW+` `mediacodec-copy`) in MPV Pro across Android Mobile and Android TV devices (Samsung Exynos/Snapdragon, MediaTek/Mali, Qualcomm Adreno, TV boxes).
- Eliminate the false permanent "unsupported device" lockout from v2.3.3 and automatically heal upgraded devices.
- Support modern rendering (`gpu-next` with Vulkan and OpenGL ES) alongside `gpu` + OpenGL ES fallback, custom shaders (Anime4K), and 16 KB ELF page alignment on all native libraries.
- Maintain Standard engine as default, LGPL-2.1+ / GPLv3 compliance, and Android TV D-pad focus/readability standards.

## Architecture Overview
The fix addresses four layers:
1. **Native FFmpeg Build (`scripts/build_ffmpeg.sh`):** Enable `--enable-jni --enable-mediacodec`, MediaCodec decoders, Annex-B BSFs, API 26 target, and `-Wl,-z,max-page-size=16384`.
2. **Native libplacebo/libmpv Build (`scripts/build_mpv_android.sh`):** Build static `shaderc` (Apache-2.0) and enable `-Dvulkan=enabled -Dshaderc=enabled` alongside `-Dopengl=enabled` in `libplacebo`.
3. **Engine & Preferences (`VideoPlaybackEngine.kt`, `MpvVideoEngine.kt`, `PlayerPreferencesManager.kt`, `UFMPlayerActivity.kt`):** Add `MpvRendererMode`, remove permanent device banning on `vd/warn` / stream errors, auto-migrate stale v2.3.3 `MPV_SUPPORT_UNSUPPORTED` flags, and implement a clean per-stream fallback chain (`gpu-next/Vulkan` → `gpu/OpenGL ES`, `HW/HW+` → `SW` → `Standard` for current stream only).
4. **Settings & Quick Menu UI (`MediaPlayerSettingsActivity.kt`, `PlayerQuickMenuDialog.kt`, `SettingsBackupManager.kt`):** Expose `MpvRendererMode` in Mobile/TV settings and player quick menu, and register the preference in backup/restore.

## Files to Create
None.

## Files to Modify
### `scripts/build_ffmpeg.sh` — Enable MediaCodec JNI & 16 KB alignment
- **What:** Bump API level from `21` to `26`, add `--enable-jni --enable-mediacodec`, MediaCodec decoders (`h264_mediacodec`, `hevc_mediacodec`, `vp8_mediacodec`, `vp9_mediacodec`, `av1_mediacodec`, `mpeg4_mediacodec`, `mpeg2_mediacodec`), `--enable-bsf=h264_mp4toannexb,hevc_mp4toannexb`, and `--extra-ldflags="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"`.

### `scripts/build_mpv_android.sh` — Enable Vulkan + shaderc in libplacebo
- **What:** Build static `shaderc` (Apache-2.0) and configure `libplacebo` with `-Dopengl=enabled -Dvulkan=enabled -Dshaderc=enabled`. Rebuild `libass.so` and `libmpv.so` for `arm64-v8a` and `armeabi-v7a`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/VideoPlaybackEngine.kt` — Add `MpvRendererMode`
- **What:** Add `MpvRendererMode` enum (`AUTO`, `GPU_NEXT_VULKAN`, `GPU_NEXT_OPENGL`, `GPU_OPENGL`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt` — Renderer pref & remove false device ban
- **What:** Add `KEY_MPV_RENDERER_MODE` getters/setters and `KEY_MPV_SUPPORT_VERSION` (`v2`) migration to clear stale `MPV_SUPPORT_UNSUPPORTED` flags from v2.3.3.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt` — Configurable renderer & per-stream fallback
- **What:** Remove the `vd/warn` permanent-unsupported trigger; implement `setRendererMode(mode, hasVulkan)`; auto-downgrade `vo`/`vulkan` init errors to `gpu` + `opengl` for the session; keep per-stream `SW` and `Standard` fallback.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` — Pass renderer mode & stop permanent ban
- **What:** Pass `MpvRendererMode` and Vulkan hardware capability to `MpvVideoEngine`; stop persisting `MPV_SUPPORT_UNSUPPORTED` on per-stream failures in `onEngineFallbackRequired`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/MediaPlayerSettingsActivity.kt` & layouts (`activity_media_player_settings.xml`, `activity_media_player_settings_tv.xml`)
- **What:** Add `cardVideoRenderer` / `txtVideoRendererSubtitle` in both Mobile and TV layouts, following UFM TV D-pad focus and frosted-glass unfocused standards.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerQuickMenuDialog.kt`
- **What:** Add Renderer selector chips when `activeEngine == VideoEngineType.MPV_PRO`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` & `app/src/main/res/values/strings.xml`
- **What:** Register `KEY_MPV_RENDERER_MODE` in backup/restore and add renderer mode strings.

## Data Model
- `MpvRendererMode` enum (`AUTO`, `GPU_NEXT_VULKAN`, `GPU_NEXT_OPENGL`, `GPU_OPENGL`) stored as string in `ufm_player_prefs` under `mpv_renderer_mode`.
- `mpv_support_version` (`Int`, value `2`) in `ufm_player_prefs` to auto-clear stale v2.3.3 `MPV_SUPPORT_UNSUPPORTED` flags.

## Dependencies
- `shaderc` (Apache-2.0) built statically in `scripts/build_mpv_android.sh` for `libplacebo` Vulkan shader compilation.

## Test Plan
- Native binary verification (`llvm-readelf -lW` for `0x4000` 16 KB alignment, `llvm-nm` for `mediacodec` & `av_jni_set_java_vm`).
- JUnit tests in `PlayerPreferencesManagerTest.kt` and `MpvRxPlayerUnitTests.kt` via `./gradlew testMobileGoogleDebugUnitTest testTvGoogleDebugUnitTest`.
- APK build verification via `./gradlew assembleMobileGoogleDebug assembleTvGoogleDebug assembleMobileFossDebug`.
- Manual verification on Samsung Mobile & Android TV (local, SAF `content://`, SMB/network, external subtitles/audio, Anime4K shaders, TV D-pad focus).

## Risks & Mitigations
- **Broken Vulkan drivers on budget TV boxes / older Mali:** `AUTO` and explicit Vulkan modes catch `vo`/`vulkan`/`libplacebo` init errors and automatically downgrade to `vo=gpu` + `gpu-api=opengl`.
- **APK size growth from `shaderc`:** Build `shaderc` statically with `-O2` and strip `libmpv.so` with `llvm-strip --strip-unneeded`.
