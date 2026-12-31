# Specification: MPV Pro Software AV1 Decoding (`libdav1d`) & Instant Unplayable-Codec Fallback

**Target Version Baseline:** `2.3.9` (`appVersionCode = 340` Mobile / `341` TV)  
**Triggering Evidence:** Live ADB logcat capture from Samsung Galaxy A34 5G (`SM-A346E`, MediaTek Dimensity 1080, Android 16 / API 36) playing VP9 vs. AV1 videos in UFM Media Player (`UFMPlayerActivity` / `MpvVideoEngine`).

---

## Overview

Enable native software AV1 video decoding (8-bit SDR and 10-bit HDR) inside UFM's **MPV Pro Engine** by compiling VideoLAN's **`dav1d` (`libdav1d` 1.6.0, BSD-2-Clause)** statically into UFM's bundled **FFmpeg 8.1.2** (`libavcodec.so`), while remaining 100% compliant with **FOSS (GPLv3)**, **Google Play (LGPLv2.1 §6 + 16 KB page alignment + zero `TEXTREL`)**, and **Amazon Appstore (LGPLv2.1 §6)** legal and technical requirements. In parallel, add a defense-in-depth **fast-fallback codec failure detector** and playback-position preservation fix in `MpvVideoEngine.kt` so that any future uncompiled/unsupported video codec (e.g., VVC/H.266) falls back to the Standard Engine (Media3/ExoPlayer) immediately instead of playing 9–12 seconds of audio-only black screen.

---

## Platform & Flavour Scope

- **Platforms:** Android Mobile (Phones & Tablets) and Android TV / Fire TV (`arm64-v8a` and `armeabi-v7a` native media ABIs; `x86`/`x86_64` continue using Media3/ExoPlayer).
- **Store Flavours:** All flavours — **FOSS (GitHub / F-Droid, GPLv3)**, **Google Play (LGPLv2.1 §6)**, and **Amazon Appstore (LGPLv2.1 §6)**.
- **Browser / Player Modes:** All video playback entry points using `UFMPlayerActivity` / `MpvVideoEngine` (Standalone, Tabbed, Twin Window embedded/dual player, Local, SAF, Network/Cloud HTTP proxy).

---

## User Stories

- As a **UFM Media Player user on a phone or TV without hardware AV1 decoding** (e.g., MediaTek Dimensity 1080, older Snapdragon/Exynos/Amlogic SoCs), I want AV1 videos (8-bit and 10-bit) to play directly in **MPV Pro Engine** with full MPV features (libass subtitles, HDR tone mapping, shaders, picture adjustments, audio delay) instead of playing audio-only for 10 seconds and dropping to Standard Engine.
- As a **UFM Media Player user opening a video encoded with an unsupported codec**, I want the player to detect the missing video decoder immediately and switch cleanly to Standard Engine at the exact current position without sitting on a 9–12 second black screen or displaying a misleading *"Switched to Software decoding"* notification.
- As a **FOSS / F-Droid / Google Play / Amazon distributor or auditor**, I want FFmpeg to remain strictly **LGPL-2.1-or-later (`--disable-gpl --disable-nonfree`)**, `dav1d` to be accurately attributed under **BSD-2-Clause** (and royalty-free AOM Patent License 1.0) in both `THIRD_PARTY_NOTICES.md` and the in-app Open Source Licenses screen, and the reproducible build script (`scripts/build_ffmpeg.sh`) to remain complete and 16 KB / zero-`TEXTREL` compliant.

---

## Functional Requirements

### Track A — Native FFmpeg 8.1.2 + Static `libdav1d` Build
- **FR-01 (Reproducible Static `libdav1d` Build in `scripts/build_ffmpeg.sh`):** Update `scripts/build_ffmpeg.sh` to download and build a pinned upstream release of VideoLAN **`dav1d` 1.6.0** (`BSD-2-Clause`) as a static library (`--default-library=static`, `-fPIC`, `-Denable_asm=true`, `-Dbitdepths="['8','16']"`, tools/tests/examples/docs disabled) for both `arm64-v8a` and `armeabi-v7a` (API 26), self-bootstrapping `meson`/`ninja` if absent.
- **FR-02 (FFmpeg `libdav1d` Integration & Symbol Isolation):** Configure FFmpeg 8.1.2 with `--enable-libdav1d --enable-decoder=libdav1d` (retaining `--disable-gpl --disable-nonfree --enable-shared --disable-static --enable-jni --enable-mediacodec` and existing `av1,av1_mediacodec` decoders), linking `libdav1d.a` statically into `libavcodec.so` with `-Wl,--exclude-libs,libdav1d.a` so zero `dav1d_*` symbols are exported globally and zero collision occurs with `avif-coder`'s bundled shared `libdav1d.so`.
- **FR-03 (ELF 16 KB Alignment, Zero `TEXTREL`, and ABI Stability Verification):** Extend `scripts/build_ffmpeg.sh` to verify:
  1. All `arm64-v8a` FFmpeg `.so` `LOAD` segments have `0x4000` (16 KB) alignment.
  2. Both `arm64-v8a` and `armeabi-v7a` FFmpeg `.so` files have **zero `TEXTREL`** entries (`llvm-readelf -d`).
  3. `libavcodec.so` exports zero global `dav1d_*` dynamic symbols (`llvm-readelf --dyn-syms`), preserves `SONAME=libavcodec.so` and `LIBAVCODEC_62` symbol versioning (`av_jni_set_java_vm@@LIBAVCODEC_62`), and works drop-in with existing `libmpv.so` without rebuilding `libmpv.so` or `libass.so`.
- **FR-04 (Bundled `.so` Refresh):** Rebuild and commit the updated FFmpeg 8.1.2 `.so` set (`libavcodec.so`, `libavdevice.so`, `libavfilter.so`, `libavformat.so`, `libavutil.so`, `libswresample.so`, `libswscale.so`) for both `arm64-v8a` and `armeabi-v7a` from the same build run so internal `avpriv_*` symbols remain 100% consistent.

### Track B — Defense-in-Depth Instant Unplayable-Codec Fallback & Position Preservation
- **FR-05 (Pure-Kotlin Codec-Failure Classifier):** Add a plain-JUnit-testable helper (`MpvCodecFailureDetector` in `viewer/engine/`) that classifies libmpv log messages (`vd`, `lavc`, `ffmpeg/video`, `cplayer`) to distinguish:
  - **Unrecoverable missing video decoder** (e.g., `"Your platform doesn't support hardware accelerated AV1 decoding"`, `"Failed to initialize a decoder for codec"`, `"No decoder for codec"`), where retrying `mediacodec-copy`, downgrading VO, or reloading with `hwdec=no` is guaranteed to fail.
  - **Recoverable HW-only failure** (e.g., `*_mediacodec` failed to start while a software decoder is still available), which must NOT short-circuit MPV's own HW→SW fallback.
  - **Non-video / benign warnings** (subtitle, audio, attachment, or album-art codec warnings, or audio-only files), which must never trigger video engine fallback.
- **FR-06 (Instant Fallback in `MpvVideoEngine.onLog` & `MPV_EVENT_FILE_LOADED`):**
  - Hook `MpvCodecFailureDetector` into `MpvVideoEngine.kt`'s `mpvListener.onLog(...)` so that when a definitive unrecoverable video-decoder error is logged for a file with a real video track (`MpvNativeBridge.hasRealVideoTrack(...)`), `MpvVideoEngine` immediately invokes `triggerFallbackOnce(...)` instead of waiting 9–12 seconds across the no-video recovery ladder.
  - On `MPV_EVENT_FILE_LOADED`, if `hasRealVideoTrack(trackListJson)` is `true` while `video-codec` is null/empty (MPV opened no video decoder at all), immediately trigger `triggerFallbackOnce(...)` without cycling through `mediacodec-copy` / `hwdec=no`.
- **FR-07 (Preserve Playback Position Across Software-Decode Retry):** In `MpvVideoEngine.trySoftwareDecodeFallbackOrTrigger(...)`, set `pendingStartPositionMs = cachedPositionMs` before reloading `lastLoadedRequest` so legitimate HW→SW fallback retries resume at the current timestamp instead of restarting at `0:00` (and preserve the accurate position if a subsequent Standard Engine fallback occurs).
- **FR-08 (Unit Test Coverage):** Add plain-JUnit unit tests covering `MpvCodecFailureDetector` with real logcat samples (AV1 missing SW decoder, VVC/H.266 missing decoder, `av1_mediacodec` HW-only init failure, subtitle/audio/album-art negative cases).

### Track C — Legal, Licensing & Documentation Compliance (FOSS, Google Play, Amazon)
- **FR-09 (`THIRD_PARTY_NOTICES.md` Update):** Add **`dav1d` (`libdav1d` 1.6.0)** to the Bundled Native Libraries table (`License: BSD-2-Clause (AV1 covered by AOM Patent License 1.0)`, `Linking Model: Static inside libavcodec.so`, upstream VideoLAN tag URL), update the FFmpeg 8.1.2 corresponding-source bullet to list `+ static libdav1d 1.6.0 (BSD-2-Clause)` and `--enable-libdav1d`, and confirm whether any local patches were applied.
- **FR-10 (In-App Open Source Licenses Attribution):** Add `dav1d (libdav1d)` (`1.6.0`, `BSD-2-Clause`, `https://code.videolan.org/videolan/dav1d`) to:
  1. `app/src/main/res/raw/licenses_manual.json`
  2. `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/policy/LicensesActivity.kt` (`loadLibraries()` defensive guard and `staticFallback()`).
- **FR-11 (Repository Docs, Policy Strings, Terms & Changelog Sync):**
  - Update `app/src/main/res/values/strings_policy.xml` (+ sync 18 locales via `python -u translate_strings.py verify`), `URL/UFMTerms.html`, and `WEBSITE/UFM/UFMTerms.html` to include `dav1d 1.6.0 (BSD-2-Clause)` alongside FFmpeg/libmpv.
  - Update `README.md` native library notice list and FFmpeg binary size.
  - Update `size.md` with the post-rebuild `libavcodec.so` size and clarify that `libdav1d.so` is `avif-coder`'s copy while FFmpeg links `libdav1d.a` statically inside `libavcodec.so`.
  - Add a batched entry to `CHANGELOG.md` under `## [2.3.9]` (no version bump).

---

## Non-Functional Requirements

- **NFR-01 (Strict Legal & License Posture Across All Store Flavours):**
  - **FFmpeg & libmpv:** Must remain strictly **LGPL-2.1-or-later** (`--disable-gpl --disable-nonfree`, `-Dgpl=false`). Zero GPL or non-free components may be enabled in FFmpeg.
  - **Patent Compliance:** `dav1d` decodes AV1, which is covered by the royalty-free **Alliance for Open Media (AOM) Patent License 1.0**, compatible with GPLv3 §11, LGPLv2.1, F-Droid/FOSS, Google Play, and Amazon Appstore distribution.
  - **Store Editions (LGPLv2.1 §6):** `libavcodec.so` and all FFmpeg/MPV `.so` libraries remain dynamically linked via `System.loadLibrary(...)` so users can rebuild and swap them. Statically linking permissive **BSD-2-Clause** `libdav1d.a` inside `libavcodec.so` preserves full LGPLv2.1 §6 compliance.
  - **FOSS Edition (GPLv3 §6):** `scripts/build_ffmpeg.sh` provides complete, reproducible corresponding-source build instructions for the exact pinned `dav1d` + FFmpeg versions.
- **NFR-02 (Android 15+/17 & Google Play Binary Requirements):**
  - Mandatory 16 KB ELF page-size alignment (`Align = 0x4000`) on all `arm64-v8a` `LOAD` segments.
  - Zero `TEXTREL` dynamic entries on both `arm64-v8a` and `armeabi-v7a`.
  - Zero duplicate `libdav1d.so` packaging conflict with `implementation(libs.avif.coder)`.
- **NFR-03 (Performance & Footprint):**
  - Full ARM NEON assembly enabled (`-Denable_asm=true`) for smooth real-time 1080p/4K software AV1 decoding on mid-range mobile and TV ARM CPUs.
  - Stripped `libavcodec.so` size increase bounded to approximately `+0.6–0.8 MB` per ARM ABI.
- **NFR-04 (No Regressions):**
  - Devices **with** hardware AV1 MediaCodec decoders must still prefer hardware decoding (`av1_mediacodec`) in `DecoderMode.AUTO` / `HW` and only use `libdav1d` when hardware decoding is unavailable or `DecoderMode.SW` is selected.
  - All existing codecs (H.264, HEVC, VP8, VP9, MPEG-4, MPEG-2) and FFmpeg tools (`FFmpegMediaHelper`, `FFmpegThumbnailHelper`) must continue working identically.
- **NFR-05 (No Unintended UI / TV Focus Impact):** No Android TV or Mobile layout/dialog UI changes are introduced; existing `LicensesActivity` cards render the new `dav1d` entry using the existing compliant layout.

---

## Edge Cases & Error States

- **AV1 hardware decoder present vs. absent:** On SoCs with hardware AV1 (e.g., newer Snapdragon/Dimensity/Tensor/Amlogic S905X4), MPV tries `av1_mediacodec` first and succeeds in hardware; on SoCs without hardware AV1 (e.g., SM-A346E Dimensity 1080), `av1_mediacodec` fails and MPV seamlessly falls back to `libdav1d` in software — playing video + audio immediately inside MPV without falling back to Standard Engine.
- **10-bit HDR AV1 streams:** `dav1d` built with `-Dbitdepths="['8','16']"` decodes both 8-bit SDR and 10-bit HDR AV1 cleanly, allowing MPV's HDR-to-SDR tone mapping to work on AV1 HDR content.
- **`avif-coder` coexistence:** Both `avif-coder` (`libdav1d.so`) and `libavcodec.so` (static `libdav1d.a` with `-Wl,--exclude-libs,libdav1d.a`) coexist in the same process with zero APK merge conflicts and zero runtime symbol collisions.
- **Audio-only files & embedded album art:** `MpvCodecFailureDetector` must ignore non-video codec failures and never trigger Standard Engine fallback for audio-only files (`.mp3`, `.flac`, `.m4a`, etc.) or cover art attachments.
- **Subtitle / secondary audio track codec errors:** An unsupported subtitle or secondary track codec warning must not abort valid video playback.
- **`x86` / `x86_64` emulators:** FFmpeg/libmpv are not bundled on x86 ABIs; Standard Engine (Media3/ExoPlayer) continues to be used as before.
- **Android `dav1d.pc` `-lpthread` quirk:** If Meson writes `-lpthread` into `dav1d.pc`, `build_ffmpeg.sh` strips it because Android NDK provides pthreads in `libc` (no `libpthread.so`).

---

## Out of Scope

- Rebuilding `libmpv.so` or `libass.so` (verified ABI-compatible via `LIBAVCODEC_62` and dynamic decoder lookup).
- Adding AV1 encoding (`libaom` / `libsvtav1`) or any GPL/nonfree codecs to FFmpeg.
- Shipping FFmpeg/libmpv for `x86` or `x86_64` ABIs.
- Editing `SECURITY.md` or bumping `appVersionName` / `appVersionCode`.
- Modifying `UFMPlayerActivity.kt` UI layouts or Android TV dialogs.

---

## Success Criteria

- [ ] `scripts/build_ffmpeg.sh` cleanly cross-compiles static `dav1d` 1.6.0 (`-Denable_asm=true`, `8` + `16` bitdepths) and FFmpeg 8.1.2 (`--disable-gpl --disable-nonfree --enable-libdav1d --enable-decoder=libdav1d`) for both `arm64-v8a` and `armeabi-v7a`.
- [ ] Post-build ELF verification passes: `0x4000` (16 KB) alignment on all `arm64-v8a` `LOAD` segments, zero `TEXTREL` on both ABIs, zero global `dav1d_*` dynamic exports in `libavcodec.so`, and `av_jni_set_java_vm@@LIBAVCODEC_62` intact.
- [ ] On the attached `SM-A346E` phone, both the VP9 video and the AV1 video play with full video + audio directly inside **MPV Pro Engine** (zero 10-second audio-only stall, zero fallback to Standard Engine).
- [ ] `MpvCodecFailureDetector` + `MpvVideoEngine.kt` fast-fallback and position-preservation fixes are implemented and pass plain JUnit unit tests (`./gradlew testMobileGoogleDebugUnitTest`).
- [ ] Both `assembleMobileGoogleDebug` and `assembleMobileFossDebug` (and release check if needed) build cleanly with zero `libdav1d.so` native library merge conflicts.
- [ ] `THIRD_PARTY_NOTICES.md`, `app/src/main/res/raw/licenses_manual.json`, `LicensesActivity.kt`, `README.md`, `size.md`, and `CHANGELOG.md` (under `## [2.3.9]`, no version bump) are updated and legally compliant across FOSS, Google Play, and Amazon Appstore.

---

## Technical Audit Findings & Exact Fix Blueprint (Per Track)

> Grouped into non-overlapping file-ownership tracks so `/plan`, `/tasks`, and `/implement` can execute tracks concurrently via parallel subagents without re-auditing.

### Track A — Native FFmpeg 8.1.2 + Static `libdav1d` Build
- **Owned files:**
  - `scripts/build_ffmpeg.sh`
  - `app/src/main/jniLibs/arm64-v8a/lib{avcodec,avdevice,avfilter,avformat,avutil,swresample,swscale}.so`
  - `app/src/main/jniLibs/armeabi-v7a/lib{avcodec,avdevice,avfilter,avformat,avutil,swresample,swscale}.so`
  - `app/src/main/cpp/ffmpeg_include/**` (auto-refreshed by `build_ffmpeg.sh`)
- **FR-01 / FR-02 / FR-03 / FR-04** (`scripts/build_ffmpeg.sh:23-193`):
  - **Root cause:** `build_ffmpeg.sh:124` enables `--enable-decoder=av1`, which builds only `libavcodec/av1dec.c` (FFmpeg's hwaccel-only stub). Binary inspection confirmed `libavcodec.so` contains `av1` and `av1_mediacodec` with zero `dav1d` symbols. Meanwhile, `app/build.gradle.kts:475` (`avif-coder`) already ships a shared `libdav1d.so`, so FFmpeg's `libdav1d` must be statically linked.
  - **Exact fix:**
    1. Pin `DAV1D_VERSION="1.6.0"`, download `https://code.videolan.org/videolan/dav1d/-/archive/${DAV1D_VERSION}/dav1d-${DAV1D_VERSION}.tar.bz2`, and self-bootstrap `meson 1.7.2` + `ninja 1.12.1` (reusing the pattern from `scripts/build_mpv_android.sh:75-97`).
    2. For each ABI (`arm64-v8a` / `armeabi-v7a`, API 26), generate a Meson cross-file with `c_args = ['-O3', '-fPIC']` and run `meson setup` with `--default-library=static --buildtype=release -Denable_asm=true -Dbitdepths="['8','16']" -Denable_tools=false -Denable_tests=false -Denable_examples=false -Denable_docs=false` into `${dav1d_stage}`. (Clang/GAS handles ARM `.S` assembly — `nasm` is not needed for ARM ABIs.)
    3. Strip any `-lpthread` from `${dav1d_stage}/lib/pkgconfig/dav1d.pc`, export `PKG_CONFIG_LIBDIR`/`PKG_CONFIG_PATH`, and add to FFmpeg `./configure` (lines 98–143):
       - `--pkg-config="pkg-config"` and `--pkg-config-flags="--static"`
       - `--enable-libdav1d`
       - `--enable-decoder=libdav1d` (keeping `--disable-gpl --disable-nonfree` and existing `av1,av1_mediacodec`)
       - `-I${dav1d_stage}/include` in `--extra-cflags`
       - `-L${dav1d_stage}/lib -Wl,--exclude-libs,libdav1d.a` in `--extra-ldflags`
    4. Extend post-build verification (lines 170–181) to verify:
       - `0x4000` (16 KB) `LOAD` alignment on `arm64-v8a`
       - Zero `TEXTREL` via `llvm-readelf -d` on both `arm64-v8a` and `armeabi-v7a`
       - Zero global `dav1d_*` exports via `llvm-readelf --dyn-syms libavcodec.so`
       - `av_jni_set_java_vm` exported in `libavcodec.so`
    5. Run `build_ffmpeg.sh` to regenerate all 7 FFmpeg `.so` libraries for both ABIs (do **not** rebuild `libmpv.so` or `libass.so` — verified `LIBAVCODEC_62` ABI-compatible).

### Track B — MPV Defense-in-Depth Instant Fallback, Position Preservation & Unit Tests
- **Owned files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvCodecFailureDetector.kt` (new)
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt`
  - `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvCodecFailureDetectorTest.kt` (new)
- **FR-05 / FR-06 / FR-07 / FR-08**:
  - **Root cause:**
    1. `MpvVideoEngine.kt:268-335` (`mpvListener.onLog`) ignores all `vd` / `lavc` / `ffmpeg/video` / `cplayer` decoder errors. When a file has an undecodable video track with playable audio, `MPV_EVENT_FILE_LOADED` fires normally and `scheduleNoVideoWatchdog` (`lines 563-634`) burns 9–12s cycling through `mediacodec-copy` (+3s), `vo=gpu` (+3s if gpu-next), and `hwdec=no` reload (+3s) before calling `triggerFallbackOnce`.
    2. `MpvVideoEngine.kt:641-665` (`trySoftwareDecodeFallbackOrTrigger`) reloads `lastLoadedRequest` without restoring `pendingStartPositionMs = cachedPositionMs`, causing legitimate SW retries to restart at `0:00`.
  - **Exact fix:**
    1. Create pure-Kotlin `MpvCodecFailureDetector.kt` with `isUnrecoverableVideoDecoderError(prefix: String, level: String, text: String): Boolean` matching definitive no-SW-decoder failures (`"doesn't support hardware accelerated"` + `"decoding"`, `"failed to initialize a decoder for codec"`, `"no decoder for codec"`, etc.) while explicitly returning `false` for `*_mediacodec` HW-only failures and non-video prefixes (`ad`, `ao`, `sub`, `sd`).
    2. In `MpvVideoEngine.kt:268-335` (`onLog`), add a branch calling `MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(...)`; on match, post to `mainHandler` to check `MpvNativeBridge.hasRealVideoTrack(track-list)` and immediately call `triggerFallbackOnce("MPV has no decoder for video codec: $trimmed")`.
    3. In `MpvVideoEngine.kt:151-169` (`MPV_EVENT_FILE_LOADED`), if `hasRealVideoTrack(trackListJson)` is `true` and `MpvNativeBridge.getPropertyString("video-codec").isNullOrBlank()`, immediately call `triggerFallbackOnce("MPV could not initialize a video decoder")` instead of scheduling the 9s watchdog ladder.
    4. In `MpvVideoEngine.kt:641-665` (`trySoftwareDecodeFallbackOrTrigger`), set `pendingStartPositionMs = cachedPositionMs` before calling `loadResolvedMedia(req)`.
    5. Add `MpvCodecFailureDetectorTest.kt` covering all positive and negative log cases.

### Track C — Legal, Licensing & Documentation Compliance
- **Owned files:**
  - `THIRD_PARTY_NOTICES.md`
  - `app/src/main/res/raw/licenses_manual.json`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/policy/LicensesActivity.kt`
  - `README.md`
  - `size.md`
  - `CHANGELOG.md`
- **FR-09 / FR-10 / FR-11**:
  - **Root cause:** Adding `libdav1d` to FFmpeg requires BSD-2-Clause attribution across both repository legal notices and the in-app Open Source Licenses UI to satisfy BSD-2-Clause redistribution terms, GPLv3 §6 (FOSS), and LGPLv2.1 §6 (Google Play / Amazon).
  - **Exact fix:**
    1. `THIRD_PARTY_NOTICES.md:11-39`: Add `dav1d` (`1.6.0`, `BSD-2-Clause` + AOM Patent License 1.0 note, `Static inside libavcodec.so`, VideoLAN tag URL) to the table and update the FFmpeg 8.1.2 corresponding-source entry.
    2. `app/src/main/res/raw/licenses_manual.json:38-55`: Add `org.videolan:dav1d` (`1.6.0`, `BSD-2-Clause`).
    3. `LicensesActivity.kt:198-233` & `269-307`: Add `dav1d (libdav1d)` defensive guard and `staticFallback()` entry.
    4. `README.md:181,417` and `size.md:72,87,129-131`: Sync native library notice list, updated `libavcodec.so` binary size, and static-vs-`avif-coder` `libdav1d` note.
    5. `CHANGELOG.md:8-30`: Add a single batched entry under `## [2.3.9]` (no version bump) during `/implement`.
