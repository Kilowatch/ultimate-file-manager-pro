# Implementation Plan: MPV Pro Parity & Power-User Enhancements

## Goals
Align UFM's MPV Pro Engine with `mpv-android`, `mpvRx`, `REX-Player`, and `Mpv-infinity` by implementing shader-safe `HW+` auto-switching, Smooth Motion (frame interpolation), Rendering Quality Profiles, Audio Pitch Correction, bundled MIT Anime4K v4 presets, and a custom `mpv.conf` editor across Mobile and Android TV.

## Architecture Overview
1. **Preferences & Backup (`VideoPlaybackEngine.kt`, `PlayerPreferencesManager.kt`, `SettingsBackupManager.kt`):** Add `MpvQualityProfile` (`FAST`, `BALANCED`, `HIGH`), `Anime4kPreset` (`FAST`, `BALANCED`, `HIGH`), `interpolation`, and `audio-pitch-correction` preferences, plus Base64 `mpv.conf` backup/restore (64 KB cap).
2. **Engine Resilience (`MpvVideoEngine.kt`):** Session-only `mediacodec-copy` (`HW+`) override when shaders are active under `Auto`/`HW`, live `interpolation`/`tscale`/`video-sync`, `scale`/`dscale`/`cscale`/`hdr-compute-peak` profiles, `audio-pitch-correction`, and safe `mpv.conf` fallback if malformed.
3. **Bundled Anime4K v4 (`assets/shaders/anime4k/`, `ShaderManager.kt`, `ShaderManagerDialog.kt`):** Bundle MIT-licensed Anime4K v4 `.glsl` files and expose 1-tap `Fast`, `Balanced`, and `High` preset chips.
4. **Player & Settings UI (`VideoTuningDialog.kt`, `AudioTuningDialog.kt`, `UFMPlayerActivity.kt`, `MediaPlayerSettingsActivity.kt`, `dialog_mpv_conf_editor*.xml`):** Expose live toggles/chips in-player and defaults + `mpv.conf` glass editor in Settings (Mobile & Android TV).
5. **Licensing & Translations (`strings.xml`, `strings_policy.xml`, `UFMTerms.html`, `licenses.json`):** Add Anime4K MIT attribution and run `translate_strings.py verify`.

## Files to Create
- `app/src/main/assets/shaders/anime4k/*.glsl` — MIT-licensed Anime4K v4 shader passes.
- `app/src/main/res/layout/dialog_mpv_conf_editor.xml` & `dialog_mpv_conf_editor_tv.xml` — `UFMStandard` glass edit dialogs for `mpv.conf`.

## Files to Modify
- `VideoPlaybackEngine.kt`, `PlayerPreferencesManager.kt`, `SettingsBackupManager.kt`
- `MpvVideoEngine.kt`, `ShaderManager.kt`, `ShaderManagerDialog.kt`
- `VideoTuningDialog.kt`, `AudioTuningDialog.kt`, `UFMPlayerActivity.kt`
- `MediaPlayerSettingsActivity.kt`, `activity_media_player_settings.xml`, `activity_media_player_settings_tv.xml`
- `strings.xml`, `strings_policy.xml`, `URL/UFMTerms.html`, `res/raw/licenses.json`

## Data Model
- `MpvQualityProfile` (`FAST`, `BALANCED`, `HIGH`), `Anime4kPreset` (`FAST`, `BALANCED`, `HIGH`), stored in `ufm_player_prefs`; `mpv.conf` stored in `filesDir/mpv_config/mpv.conf`.

## Dependencies
None (Anime4K v4 `.glsl` shaders are plain-text MIT assets; no new Gradle or native libraries).

## Test Plan
- Plain-JUnit tests in `MpvRxPlayerUnitTests.kt`, `.\gradlew.bat testMobileGoogleDebugUnitTest --tests "*.MpvRxPlayerUnitTests"`, `.\gradlew.bat assembleMobileGoogleDebug`, `.\gradlew.bat assembleTvGoogleDebug`, and `python -u translate_strings.py verify`.

## Risks & Mitigations
- **Malformed `mpv.conf` breaking `mpv_initialize()`:** Catch init failure `< 0`, back up `mpv.conf` to `mpv.conf.bak`, re-init with `config=no`, and notify user without banning MPV Pro.
