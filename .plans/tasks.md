# Task List: MPV Pro Software AV1 Decoding (`libdav1d` 1.6.0) & Instant Unplayable-Codec Fallback

**References:** `.plans/spec.md`, `.plans/plan.md`, `.plans/clarifications.md`  
**Target Version Baseline:** `2.3.9` (no version bump during `/implement`)

---

## Setup
- [x] [T001] [P] Update `app/src/main/res/values/strings_policy.xml` (lines 220–228 and 279–287) to add `dav1d 1.6.0 (BSD-2-Clause)` alongside FFmpeg/libmpv/libplacebo, and clean any modified array keys from `values-*/strings_policy.xml` per the String Updates & Translation Cleanup rule — priority so translation sync can launch immediately in parallel.
- [x] [T002] [P] Run `python -u translate_strings.py verify` to sync translations across all 18 locales (launch immediately after `T001`, in parallel with remaining tracks; verify completion before final git commit).

---

## Foundation
- [x] [T003] [P] Update `scripts/build_ffmpeg.sh` to pin `DAV1D_VERSION="1.6.0"`, auto-detect NDK prebuilt toolchain (`linux-x86_64` / `windows-x86_64`), self-bootstrap `meson 1.7.2` + `ninja 1.12.1`, cross-compile static `libdav1d.a` (`--default-library=static`, `-fPIC`, `-Denable_asm=true`, `-Dbitdepths="['8','16']"`, tools/tests/examples/docs disabled) per ABI (`arm64-v8a`, `armeabi-v7a`, API 26), strip `-lpthread` from `dav1d.pc`, enable `--enable-libdav1d --enable-decoder=libdav1d` with `--disable-gpl --disable-nonfree` and `-Wl,--exclude-libs,libdav1d.a`, and add automated post-build ELF checks (`0x4000` 16 KB alignment on `arm64-v8a`, zero `TEXTREL` on both ABIs, zero global `dav1d_*` exports in `libavcodec.so`, `av_jni_set_java_vm` intact).

---

## Feature Implementation

### Track A — Native FFmpeg 8.1.2 + Static `libdav1d` 1.6.0 Build
> **Owned files:** `scripts/build_ffmpeg.sh`, `app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/lib{avcodec,avdevice,avfilter,avformat,avutil,swresample,swscale}.so`, `app/src/main/cpp/ffmpeg_include/**`

- [x] [T004] [P] Run `scripts/build_ffmpeg.sh` in WSL 1 Ubuntu (with 180s heartbeat) to build and install the refreshed 7 FFmpeg 8.1.2 `.so` binaries for both `arm64-v8a` and `armeabi-v7a`, confirming all automated ELF verification gates pass (`0x4000` alignment on `arm64-v8a`, zero `TEXTREL` on both ABIs, zero global `dav1d_*` dynamic exports, `libdav1d` compiled in, `av_jni_set_java_vm` intact, and zero rebuild of `libmpv.so`/`libass.so`).

### Track B — MPV Defense-in-Depth Instant Fallback, Position Preservation & Unit Tests
> **Owned files:** `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvCodecFailureDetector.kt`, `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt`, `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvCodecFailureDetectorTest.kt`

- [x] [T005] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvCodecFailureDetector.kt` (pure Kotlin, zero `android.util.Log` imports) implementing `isUnrecoverableVideoDecoderError(prefix, level, text)` and `isLoadedVideoTrackMissingDecoder(hasRealVideoTrack, videoCodec)`.
- [x] [T006] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt`:
  1. Hook `MpvCodecFailureDetector.isUnrecoverableVideoDecoderError` into `mpvListener.onLog` (guarded by `hasRealVideoTrack`) to call `triggerFallbackOnce(...)` immediately on definitive missing-video-decoder errors.
  2. Hook `MpvCodecFailureDetector.isLoadedVideoTrackMissingDecoder` into `MPV_EVENT_FILE_LOADED` to fast-fallback if a real video track has no initialized `video-codec`.
  3. Preserve `pendingStartPositionMs = cachedPositionMs` inside `trySoftwareDecodeFallbackOrTrigger` before reloading `lastLoadedRequest`.
- [x] [T007] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvCodecFailureDetectorTest.kt` covering real SM-A346E AV1 hwaccel-only stub logs, missing VVC decoder logs, recoverable `*_mediacodec` HW-only errors, non-video/audio/subtitle negative cases, and `isLoadedVideoTrackMissingDecoder` cases; verify tests fail on unguarded defect before confirming green pass.

### Track C — Legal, Licensing & Documentation Compliance
> **Owned files:** `THIRD_PARTY_NOTICES.md`, `app/src/main/res/raw/licenses_manual.json`, `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/policy/LicensesActivity.kt`, `URL/UFMTerms.html`, `WEBSITE/UFM/UFMTerms.html`, `README.md`, `size.md`, `FEATURES_TECHNICAL.md`

- [x] [T008] Update `THIRD_PARTY_NOTICES.md` to add `dav1d` (`1.6.0`, `BSD-2-Clause` + AOM Patent License 1.0, `Static inside libavcodec.so`, VideoLAN tag URL) and update the FFmpeg 8.1.2 corresponding-source entry to list `+ static libdav1d 1.6.0` and `--enable-libdav1d`.
- [x] [T009] Update `app/src/main/res/raw/licenses_manual.json` and `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/policy/LicensesActivity.kt` (`loadLibraries()` guard and `staticFallback()`) to include `dav1d (libdav1d)` `1.6.0` (`BSD-2-Clause`).
- [x] [T010] Update `URL/UFMTerms.html` and `WEBSITE/UFM/UFMTerms.html` to include `dav1d` `1.6.0` (`BSD-2-Clause`) alongside FFmpeg/libmpv/libplacebo.
- [x] [T011] Update `README.md`, `size.md`, and `FEATURES_TECHNICAL.md` with the post-rebuild `libavcodec.so` binary sizes, `dav1d` notice list entry, static-vs-`avif-coder` `libdav1d` clarification, and MPV Pro software AV1 decoding note.

---

## Code Review
- [x] [T012] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval).

---

## Polish & Testing
- [x] [T013] Run unit tests (`./gradlew testMobileGoogleDebugUnitTest`) and verify all `MpvCodecFailureDetectorTest` and existing MPV/player tests pass.
- [x] [T014] [P] Build mobile Google debug APK (`./gradlew assembleMobileGoogleDebug`) and verify zero `libdav1d.so` native library merge conflicts with `avif-coder`.
- [x] [T015] Deploy `mobileGoogleDebug` to the attached phone (`SM-A346E`, `RZCW600MY9J`), clear `adb logcat -c`, and verify both VP9 (`c2.mtk.vp9.decoder`) and AV1 (`libdav1d` inside MPV Pro Engine, zero Standard Engine fallback) playback plus **Settings → Legal → Open Source Licenses** displaying `dav1d (libdav1d) 1.6.0 — BSD-2-Clause`.
- [x] [T016] Update `CHANGELOG.md` with a single batched entry under `## [2.3.9]` (no version bump) and confirm `T002` translation verification has completed cleanly.
- [x] [T017] Stage all feature changes (excluding any unrelated dirty submodules) and make a git commit.
- [ ] [T018] Run `/reddit` (producing `.plans/reddit-post.md`) — pre-approved; do not pause for approval.
