# Implementation Plan: MPV Pro Software AV1 Decoding (`libdav1d` 1.6.0) & Instant Unplayable-Codec Fallback

**Spec Reference:** `.plans/spec.md`  
**Target Version Baseline:** `2.3.9` (`appVersionCode = 340` Mobile / `341` TV — no version bump)

---

## Goals

1. **Native Software AV1 in MPV Pro Engine:** Cross-compile VideoLAN **`dav1d` 1.6.0** ("Concorde", BSD-2-Clause, AOM Patent License 1.0) statically (`libdav1d.a`) into UFM's dynamically-linked **FFmpeg 8.1.2** (`libavcodec.so`) for `arm64-v8a` and `armeabi-v7a`, with full ARM NEON assembly and 8-bit SDR + 10-bit HDR support, so AV1 videos play directly inside MPV on devices without hardware AV1 decoding (such as the Samsung Galaxy A34 5G / SM-A346E).
2. **Zero Packaging/ABI Collisions & Zero `libmpv.so` Rebuild:** Isolate all `dav1d_*` symbols inside `libavcodec.so` (`-Wl,--exclude-libs,libdav1d.a`) to prevent any conflict with `avif-coder`'s bundled shared `libdav1d.so`, while keeping `SONAME=libavcodec.so` and `LIBAVCODEC_62` ABI intact so `libmpv.so` and `libass.so` require zero rebuild.
3. **Defense-in-Depth Instant Unplayable-Codec Fallback & Position Preservation:** Add a pure-Kotlin `MpvCodecFailureDetector` hooked into `MpvVideoEngine.kt` (`onLog` and `MPV_EVENT_FILE_LOADED`) so any future unsupported video codec falls back to Standard Engine immediately (0s vs. 9–12s black screen), and fix `trySoftwareDecodeFallbackOrTrigger` to preserve `cachedPositionMs` across SW retry reloads.
4. **100% Legal & Store-Flavour Compliance (FOSS / Google Play / Amazon):** Keep FFmpeg strictly LGPL-2.1-or-later (`--disable-gpl --disable-nonfree`), enforce 16 KB (`0x4000`) ELF alignment on `arm64-v8a` and zero `TEXTREL` on both ABIs, and update all legal/license notices (`THIRD_PARTY_NOTICES.md`, `licenses_manual.json`, `LicensesActivity.kt`, `strings_policy.xml`, `URL/UFMTerms.html`, `WEBSITE/UFM/UFMTerms.html`, `README.md`, `size.md`, `CHANGELOG.md`).

---

## Architecture Overview

```
Video Stream (AV1 / VP9 / H.264 / HEVC / Future Codec)
        │
        ▼
┌──────────────────────────────────────────────────────────┐
│ MpvVideoEngine (libmpv 0.41.0, dynamically linked)       │
│  1. Tries HW MediaCodec (e.g. av1_mediacodec)            │
│     ├─ HW decoder present ──► Plays in HW                │
│     └─ No HW AV1 decoder  ──► Falls back to libavcodec   │
│                               │                          │
│                               ▼                          │
│                     libavcodec.so (FFmpeg 8.1.2, LGPL)   │
│                     ├─ Static libdav1d.a (1.6.0, BSD-2)  │
│                     │  (symbols hidden via --exclude-libs│
│                     │   no clash with avif-coder's .so)  │
│                     └─ Decodes 8-bit & 10-bit AV1 on CPU │
│                                                          │
│  2. Defense-in-depth (unsupported future codec, e.g. VVC)│
│     ├─ MpvCodecFailureDetector (onLog)                   │
│     ├─ MPV_EVENT_FILE_LOADED (real video + blank codec)  │
│     └─ Immediate triggerFallbackOnce() ─► Media3/Exo     │
└──────────────────────────────────────────────────────────┘
```

### Key Architectural Decisions
- **Static `libdav1d.a` inside `libavcodec.so` (NOT shared `libdav1d.so`):** `app/build.gradle.kts:475` (`implementation(libs.avif.coder)`) already bundles a shared `libdav1d.so` across all 4 ABIs. Static linking with `-Wl,--exclude-libs,libdav1d.a` eliminates duplicate native library merge failures and symbol clashes, requires zero changes to `MpvNativeBridge.kt` / `CMakeLists.txt` / `build.gradle.kts`, and remains 100% compliant with LGPLv2.1 §6 (BSD-2-Clause inside dynamically-linked LGPL `libavcodec.so`).
- **`dav1d` 1.6.0 over 1.5.1:** Verified latest stable VideoLAN release (`1.6.0`, "Concorde") brings lock-free task scheduling, 6–17% lower peak memory usage, and updated AArch64 NEON assembly.
- **No `libmpv.so` / `libass.so` rebuild:** Verified via `llvm-readelf -d/-V` that `libmpv.so` links unversioned `libavcodec.so` (`LIBAVCODEC_62`) and queries FFmpeg decoders dynamically via `av_codec_iterate` / `avcodec_find_decoder`. All 7 FFmpeg `.so` libs from the same 8.1.2 build will be committed together to keep internal `avpriv_*` symbols synchronized.
- **WSL 1 Ubuntu + Windows NDK 28.2.13676358:** Confirmed on this machine (`/mnt/c/Users/Nibiru/AppData/Local/Android/Sdk/ndk/28.2.13676358`). `build_ffmpeg.sh` will self-bootstrap `meson 1.7.2` + `ninja 1.12.1` (reusing `scripts/build_mpv_android.sh:75-97`), use Clang/GAS for ARM `.S` assembly (`-Denable_asm=true`, no `nasm` needed), and auto-detect either `linux-x86_64` or `windows-x86_64` NDK toolchains.
- **Pure-Kotlin `MpvCodecFailureDetector`:** Free of `android.util.Log` so it runs cleanly under plain JUnit (`testMobileGoogleDebugUnitTest`) without Robolectric or `isReturnDefaultValues`.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvCodecFailureDetector.kt` — Pure-Kotlin MPV Video Decoder Failure Classifier
- **What:** Classifies libmpv log lines (`prefix`, `level`, `text`) to distinguish definitive unrecoverable missing-video-decoder errors from recoverable HW-only failures and non-video warnings.
- **Key details:**
  - `object MpvCodecFailureDetector` (zero Android framework imports, plain-JUnit safe).
  - `fun isUnrecoverableVideoDecoderError(prefix: String, level: String, text: String): Boolean`:
    - Only matches `level` in `("error", "fatal")` and video-relevant `prefix` (`"vd"`, `"lavc"`, `"ffmpeg/video"`, `"ffmpeg"`, `"cplayer"` — explicitly rejects `"ad"`, `"ao"`, `"sub"`, `"sd"`, `"ffmpeg/audio"`).
    - Explicitly returns `false` if message references `mediacodec` (recoverable HW-only failure where MPV's own SW fallback should proceed).
    - Returns `true` for definitive no-SW-decoder signatures:
      - `"doesn't support hardware accelerated"` and `"decoding"` (FFmpeg hwaccel-only stub, e.g. `av1`)
      - `"failed to initialize a decoder for codec"` (MPV `vd` exhausted all decoders)
      - `"no decoder for codec"`
      - `"could not find decoder for"` / `"unsupported codec"`
  - `fun isLoadedVideoTrackMissingDecoder(hasRealVideoTrack: Boolean, videoCodec: String?): Boolean`:
    - Returns `true` when `hasRealVideoTrack && videoCodec.isNullOrBlank()`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvCodecFailureDetectorTest.kt` — Plain-JUnit Unit Tests
- **What:** Verifies `MpvCodecFailureDetector` against real SM-A346E logcat lines and edge cases.
- **Key details:**
  - Positive cases: `av1: Your platform doesn't support hardware accelerated AV1 decoding.`, `Failed to initialize a decoder for codec 'vvc'`, `No decoder for codec`, `isLoadedVideoTrackMissingDecoder(true, null / "")`.
  - Negative cases: `av1_mediacodec: MediaCodec 0x0 failed to start`, `vp9_mediacodec: Unsupported or unknown profile`, `vd/warn` level messages, `ffmpeg/audio` / `ad` / `sub` errors, `isLoadedVideoTrackMissingDecoder(false, null)` (audio-only), `isLoadedVideoTrackMissingDecoder(true, "av1 (libdav1d)")`.

---

## Files to Modify

### Track A — Native FFmpeg 8.1.2 + Static `libdav1d` 1.6.0

#### `scripts/build_ffmpeg.sh` — Add static `dav1d` 1.6.0 build + FFmpeg `--enable-libdav1d` + ELF checks
- **What:**
  - Lines `23–49`: Pin `DAV1D_VERSION="1.6.0"`, auto-detect `linux-x86_64` vs. `windows-x86_64` NDK prebuilt toolchain (matching `build_mpv_android.sh:50-58`), and self-bootstrap `meson 1.7.2` + `ninja 1.12.1` into `${BUILD_ROOT}/tools` if missing.
  - Download & extract `https://code.videolan.org/videolan/dav1d/-/archive/${DAV1D_VERSION}/dav1d-${DAV1D_VERSION}.tar.bz2`.
  - Inside `build_abi()`:
    1. Generate a per-ABI Meson cross-file (`aarch64`/`armv8-a` or `arm`/`armv7-a`, `system = 'android'`, `c_args = ['-O3', '-fPIC']`, wrapper `cc` targeting `${target}${api}`).
    2. Build and install static `libdav1d.a` into `${BUILD_ROOT}/dav1d-stage-${abi}` with `--default-library=static --buildtype=release -Denable_asm=true -Dbitdepths="['8','16']" -Denable_tools=false -Denable_tests=false -Denable_examples=false -Denable_docs=false`.
    3. Strip any `-lpthread` from `${dav1d_stage}/lib/pkgconfig/dav1d.pc`.
    4. Export `PKG_CONFIG_LIBDIR` and `PKG_CONFIG_PATH` pointing to `${dav1d_stage}/lib/pkgconfig`.
  - Lines `98–143`: Update FFmpeg `./configure`:
    - Keep `--disable-gpl --disable-nonfree --enable-shared --disable-static --enable-jni --enable-mediacodec`.
    - Add `--pkg-config="pkg-config"`, `--pkg-config-flags="--static"`, `--enable-libdav1d`, `--enable-decoder=libdav1d`.
    - Add `-I${dav1d_stage}/include` to `--extra-cflags` and `-L${dav1d_stage}/lib -Wl,--exclude-libs,libdav1d.a` to `--extra-ldflags`.
  - Lines `170–183`: Extend post-build verification:
    - Verify `0x4000` (16 KB) `LOAD` alignment on `arm64-v8a`.
    - Verify zero `TEXTREL` via `llvm-readelf -d` on **both** `arm64-v8a` and `armeabi-v7a`.
    - Verify zero global `dav1d_*` dynamic exports in `libavcodec.so` via `llvm-readelf --dyn-syms`.
    - Verify `av_jni_set_java_vm` is exported in `libavcodec.so` and `libdav1d` is present in `libavcodec.so` strings.

#### `app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/lib{avcodec,avdevice,avfilter,avformat,avutil,swresample,swscale}.so` & `app/src/main/cpp/ffmpeg_include/**`
- **What:** Regenerated artifacts produced by running `scripts/build_ffmpeg.sh` from a single clean 8.1.2 build run.

### Track B — MPV Defense-in-Depth Fast Fallback & Position Preservation

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt`
- **What:**
  1. **`MPV_EVENT_FILE_LOADED` (lines `151–169`):** After `refreshTracksAndChapters()`, check `MpvNativeBridge.hasRealVideoTrack(trackListJson)` and `MpvNativeBridge.getPropertyString("video-codec")`. If `MpvCodecFailureDetector.isLoadedVideoTrackMissingDecoder(hasRealVideo, videoCodec)` is `true` and `!fallbackTriggeredForCurrentLoad`, immediately invoke `triggerFallbackOnce("MPV could not initialize a video decoder")` instead of arming the 9–12s watchdog ladder.
  2. **`mpvListener.onLog` (lines `268–335`):** Add an `else if (MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(prefix, level, trimmed))` branch that posts to `mainHandler` (guarding `initialized && !fallbackTriggeredForCurrentLoad`), verifies `hasRealVideoTrack` (when `track-list` is populated), and immediately calls `triggerFallbackOnce("MPV has no decoder for video codec: $trimmed")`.
  3. **`trySoftwareDecodeFallbackOrTrigger` (lines `641–665`):** Before calling `loadResolvedMedia(req)`, save `if (cachedPositionMs > 0L) pendingStartPositionMs = cachedPositionMs` so legitimate SW fallback retries resume at the current position instead of restarting from `0:00`.

### Track C — Legal, Licensing & Documentation Compliance

#### `THIRD_PARTY_NOTICES.md` (lines `11–39`)
- **What:** Add **`dav1d` (`libdav1d`)** (`1.6.0`, `BSD-2-Clause (AV1 covered by AOM Patent License 1.0)`, `Static inside libavcodec.so`, `https://code.videolan.org/videolan/dav1d/-/tags/1.6.0`) to the Bundled Native Libraries table, and update the FFmpeg 8.1.2 bullet under "Corresponding Source & Reproducible Build Scripts" to list `+ static libdav1d 1.6.0 (BSD-2-Clause)` and `--enable-libdav1d`.

#### `app/src/main/res/raw/licenses_manual.json` (after line `55`)
- **What:** Add the `org.videolan:dav1d` (`1.6.0`, `BSD-2-Clause`, `https://code.videolan.org/videolan/dav1d`) JSON object so the in-app **Settings → Legal → Open Source Licenses** screen displays `dav1d`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/policy/LicensesActivity.kt` (lines `198–233` & `269–307`)
- **What:** Add `dav1d (libdav1d)` (`1.6.0`, `BSD-2-Clause`, `https://code.videolan.org/videolan/dav1d`) to both `loadLibraries()` defensive guards and `staticFallback()`.

#### `app/src/main/res/values/strings_policy.xml` (lines `220–228`, `279–287`), `URL/UFMTerms.html` (line `1754`), & `WEBSITE/UFM/UFMTerms.html` (lines `1786–1839`)
- **What:** Add `dav1d 1.6.0 (code.videolan.org/videolan/dav1d) — AV1 software video decoder statically linked into FFmpeg libavcodec. (BSD-2-Clause)` alongside FFmpeg/libmpv/libplacebo. Per the **String Updates & Translation Cleanup** rule, sync `values-*/strings_policy.xml` and run `python -u translate_strings.py verify`.

#### `README.md` (lines `181`, `417`), `size.md` (lines `72`, `87`, `129–131`), & `CHANGELOG.md` (lines `8–30`)
- **What:**
  - `README.md`: Add `` `dav1d` `` to the native library list referencing `THIRD_PARTY_NOTICES.md` and update FFmpeg binary size after rebuild.
  - `size.md`: Update `libavcodec.so` size and clarify `libdav1d.so` is `avif-coder`'s copy while FFmpeg links `libdav1d.a` statically inside `libavcodec.so`.
  - `CHANGELOG.md`: Add a single batched entry under `## [2.3.9]` (no version bump) during `/implement`.

---

## Data Model

No Room database, SharedPreferences, or backup schema changes. Only a new stateless pure-Kotlin helper object `MpvCodecFailureDetector`.

---

## Dependencies

- **VideoLAN `dav1d` 1.6.0** (`https://code.videolan.org/videolan/dav1d/-/archive/1.6.0/dav1d-1.6.0.tar.bz2`):
  - License: **BSD-2-Clause** (permissive; already allowed in `app/build.gradle.kts:575` `licensee` allowlist).
  - Patents: AV1 covered by royalty-free **AOM Patent License 1.0**.
  - Build-time tools (already self-bootstrapped in WSL): `meson 1.7.2`, `ninja 1.12.1`, `pkg-config`, Android NDK `28.2.13676358`.
  - R8 / ProGuard impact: **Zero** (pure native C/ASM statically linked into `libavcodec.so`; no new Java/Kotlin classes needing keep rules).

---

## Test Plan

1. **Native Binary Verification (Track A):**
   - Run `scripts/build_ffmpeg.sh` in WSL 1 and verify exit code 0 for both `arm64-v8a` and `armeabi-v7a`.
   - Confirm `llvm-readelf -lW` shows `0x4000` alignment on all `arm64-v8a` `LOAD` segments.
   - Confirm `llvm-readelf -d` shows zero `TEXTREL` on both ABIs.
   - Confirm `llvm-readelf --dyn-syms libavcodec.so` exports zero global `dav1d_*` symbols and retains `av_jni_set_java_vm`.
2. **Unit Tests (Track B):**
   - Run `./gradlew testMobileGoogleDebugUnitTest` — verify all new `MpvCodecFailureDetectorTest` tests and existing `MpvRxPlayerUnitTests` / `PlaybackErrorClassifierTest` pass.
3. **Gradle Multi-Flavour Build Verification (Tracks A+B+C):**
   - Run `./gradlew assembleMobileGoogleDebug assembleMobileFossDebug` — verify clean native lib merge (zero `libdav1d.so` collision with `avif-coder`) and clean APK build.
4. **On-Device Verification (`SM-A346E`, `RZCW600MY9J`):**
   - Install updated debug build, clear `adb logcat -c`, play both the VP9 video and the AV1 video in UFM Media Player (MPV Pro Engine).
   - Verify via `adb logcat -d`:
     - VP9 video plays via `c2.mtk.vp9.decoder` (no regression).
     - AV1 video plays video + audio immediately inside **MPV Pro Engine** via `libdav1d` with **zero** fallback to Standard Engine and smooth playback/seeking.
   - Open **Settings → Legal → Open Source Licenses** and confirm `dav1d (libdav1d) 1.6.0 — BSD-2-Clause` is displayed.

---

## Risks & Mitigations

| Risk | Mitigation |
| :--- | :--- |
| **Duplicate `libdav1d.so` APK merge error with `avif-coder`** | Build `dav1d` strictly as a static archive (`--default-library=static`) and link into `libavcodec.so` with `-Wl,--exclude-libs,libdav1d.a`; verify zero global `dav1d_*` dynamic exports. |
| **WSL 1 + Windows NDK `.exe` path/quoting quirks in Meson** | Wrap NDK `clang` in small bash wrapper scripts (proven pattern from `scripts/build_mpv_android.sh:235-243`) and strip `-lpthread` from `dav1d.pc`. |
| **`TEXTREL` emitted on `armeabi-v7a` with ARM ASM** | Always pass `-fPIC` in Meson `c_args` and add an automated `llvm-readelf -d` `TEXTREL` gate in `build_ffmpeg.sh`; if ARMv7 ASM ever emits `TEXTREL`, selectively disable ASM only for `armeabi-v7a` while keeping it enabled on `arm64-v8a`. |
| **False-positive fast fallback in `MpvCodecFailureDetector`** | Restrict matching to video prefixes + `error`/`fatal` levels, explicitly ignore `mediacodec` HW-only failures, and require `hasRealVideoTrack == true` before triggering fallback. |
| **Outdated translations in `values-*/strings_policy.xml`** | Follow the String Updates & Translation Cleanup rule and run `python -u translate_strings.py verify` at the end of `/implement`. |
