# Code Review: MPV Pro Software AV1 Decoding (`libdav1d` 1.6.0) & Instant Unplayable-Codec Fallback

## Summary
Reviewed all created and modified files across Track A (`scripts/build_ffmpeg.sh`, rebuilt `arm64-v8a` & `armeabi-v7a` FFmpeg `.so` binaries), Track B (`MpvCodecFailureDetector.kt`, `MpvVideoEngine.kt`, `MpvCodecFailureDetectorTest.kt`), and Track C (`THIRD_PARTY_NOTICES.md`, `licenses_manual.json`, `LicensesActivity.kt`, `strings_policy.xml`, `URL/UFMTerms.html`, `WEBSITE/UFM/UFMTerms.html`, `README.md`, `size.md`, `FEATURES_TECHNICAL.md`). Overall architecture, legal compliance, ELF verification gates, and plain-JUnit test isolation are strong; two Major lifecycle/race guards in `MpvVideoEngine.kt` and one Suggestion in `MpvCodecFailureDetector.kt` were identified and applied immediately.

## Findings

### 🔴 Critical
- None.

### 🟠 Major
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt:341-349`** — Stale `onLog` callback race across rapid track switches: `mpvListener.onLog` posts `triggerFallbackOnce(...)` onto `mainHandler` without capturing/verifying `loadGeneration`. If the user skips from an unplayable Video A to a valid Video B before the posted lambda executes, Video A's log error could falsely trigger Standard Engine fallback on Video B. — *Fix applied: capture `val gen = loadGeneration.get()` before `mainHandler.post` and guard `if (!initialized || fallbackTriggeredForCurrentLoad || gen != loadGeneration.get()) return@post`.*
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt:163-171`** — False fallback when video track is intentionally disabled (`vid == "no"`): In background-audio mode or when the user disables the video track, `hasRealVideoTrack` is `true` while `video-codec` is legitimately blank. — *Fix applied: read `val vid = MpvNativeBridge.getPropertyString("vid")` and pass `videoTrackEnabled = !vid.equals("no", ignoreCase = true)` to `MpvCodecFailureDetector.isLoadedVideoTrackMissingDecoder(...)`.*

### 🟡 Minor
- None.

### 🔵 Suggestions
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvCodecFailureDetector.kt:59-64`** — Add `videoTrackEnabled: Boolean = true` parameter to `isLoadedVideoTrackMissingDecoder(...)` and add unit test coverage in `MpvCodecFailureDetectorTest.kt` for `videoTrackEnabled = false` (`vid=no`). — *Applied.*

## Checklist Coverage
- **Kotlin Correctness:** Clean (zero `!!`, null-safe, pure-Kotlin `object` with zero Android imports).
- **Coroutines & Flow:** N/A (no coroutines touched).
- **XML Views, Layouts & UFMStandard:** N/A (no UI layouts modified).
- **Android Lifecycle & Architecture:** 2 Major race/state guards found in `MpvVideoEngine.kt` and fixed.
- **Performance:** Clean (static `libdav1d.a` with full ARM NEON assembly; zero per-frame allocations).
- **UFM Conventions, Flavours & R8:** Clean (no R8 keep rules added, `strings_policy.xml` synced across all 18 locales via `translate_strings.py verify`, zero `foss` resource overrides affected, zero `libdav1d.so` collision with `avif-coder`, `0x4000` 16 KB alignment + zero `TEXTREL` verified).
- **Tests:** Clean (plain JUnit 4 without `android.util.Log`; `MpvCodecFailureDetectorTest` expanded with `vid=no` case).
- **Security Check Gate:** Clean (no secrets/credentials, no network/WebView/Intent surface added, pinned upstream release archives, zero `TEXTREL`, strict LGPL-2.1-or-later + BSD-2-Clause compliance).

## Verdict
**Approve** — all Major findings and Suggestions have been applied.
