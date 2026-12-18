# Task List: MPV Pro Parity & Power-User Enhancements

## Setup (Assets & Licensing)
- [x] [T001] [P] Download/add official MIT-licensed Anime4K v4 `.glsl` shader passes (`Anime4K_Clamp_Highlights.glsl`, `Anime4K_Restore_CNN_M.glsl`, `Anime4K_Restore_CNN_L.glsl`, `Anime4K_Upscale_CNN_x2_M.glsl`, `Anime4K_Upscale_CNN_x2_L.glsl`, `Anime4K_AutoDownscalePre_x2.glsl`, `Anime4K_AutoDownscalePre_x4.glsl`) into `app/src/main/assets/shaders/anime4k/` — blocking asset dependency for one-tap Anime4K presets.
- [x] [T002] Add MIT attribution for `Anime4K v4 (bloc97/Anime4K)` to `app/src/main/res/values/strings_policy.xml` (`tc_opensource`), `URL/UFMTerms.html`, and `app/src/main/res/raw/licenses.json`.

## Foundation (Data Model, Preferences, & Backup)
- [x] [T003] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/VideoPlaybackEngine.kt` to add `MpvQualityProfile` (`FAST`, `BALANCED`, `HIGH`) and `Anime4kPreset` (`FAST`, `BALANCED`, `HIGH`) enums plus `setInterpolationEnabled(enabled: Boolean)`, `setQualityProfile(profile: MpvQualityProfile)`, and `setAudioPitchCorrectionEnabled(enabled: Boolean)` interface methods with default no-ops.
- [x] [T004] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt` to add `KEY_MPV_INTERPOLATION_ENABLED` (default `false`), `KEY_MPV_QUALITY_PROFILE` (default `BALANCED`), `KEY_AUDIO_PITCH_CORRECTION` (default `true`), and `getQualityProfileLabelRes(profile)`.
- [x] [T005] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` to export and restore `filesDir/mpv_config/mpv.conf` as Base64 (`mpv_conf_base64`, 64 KB cap, UTF-8 validation) when `ufm_player_prefs` is included in backup/restore.

## Feature Implementation (Engine, Shaders, Tuning Dialogs, & Settings UI)
- [x] [T006] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt` to implement session-only `HW+` (`mediacodec-copy`) auto-override when shaders are active under `Auto`/`HW`, `setInterpolationEnabled`, `setQualityProfile`, `setAudioPitchCorrectionEnabled`, and safe `mpv.conf` fallback (`mpv.conf.bak` + `config=no` retry if `init()` fails).
- [x] [T007] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/tools/ShaderManager.kt` to add `applyAnime4kPreset(preset: Anime4kPreset)` (extracting bundled `assets/shaders/anime4k/*.glsl` to `filesDir/mpv_shaders/` and enabling the ordered chain in manifest).
- [x] [T008] Add English UI strings in `app/src/main/res/values/strings.xml` for Quality Profile, Smooth Motion (Interpolation), Audio Pitch Correction, Anime4K preset chips, and `mpv.conf` editor dialog.
- [x] [T009] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/ShaderManagerDialog.kt` to add 1-tap **Anime4K** preset chips (`Fast`, `Balanced`, `High`) at the top using `addChipRow`.
- [x] [T010] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/VideoTuningDialog.kt` and `AudioTuningDialog.kt` to add **Rendering Quality Profile** (`Fast`, `Balanced`, `High`), **Smooth Motion (Interpolation)** toggle, and **Audio Pitch Correction** toggle (persisted & included in Reset Defaults).
- [x] [T011] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` to apply saved Quality Profile, Smooth Motion, and Audio Pitch Correction in `applyAllSavedTuning(engine)` and wire live callbacks from `VideoTuningDialog` / `AudioTuningDialog`.
- [x] [T012] Create `app/src/main/res/layout/dialog_mpv_conf_editor.xml` and `app/src/main/res/layout/dialog_mpv_conf_editor_tv.xml` (`bg_dialog_glass`, `R.style.UFM_Dialog`, `TextInputLayout` OutlinedBox multiline editor, embedded Reset / Cancel / Save buttons with TV D-pad focus/unfocused standards), and add `cardMpvQualityProfile`, `cardMpvInterpolation`, and `cardMpvConfEditor` to `activity_media_player_settings.xml` and `activity_media_player_settings_tv.xml` (checking `app/src/*/res/` for flavour overrides).
- [x] [T013] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/MediaPlayerSettingsActivity.kt` to wire Quality Profile, Smooth Motion switch, and the `mpv.conf` glass editor dialog (with 64 KB cap and Reset action), visible when MPV Pro is active.

## Polish & Testing
- [x] [T014] Add unit tests in `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/MpvRxPlayerUnitTests.kt` and `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManagerTest.kt` for `MpvQualityProfile`, `Anime4kPreset`, `mpv.conf` validation, and new preference defaults/persistence.
- [x] [T015] Run plain-JUnit tests via `.\gradlew.bat testMobileGoogleDebugUnitTest --tests "*.MpvRxPlayerUnitTests" --tests "*.PlaybackErrorClassifierTest"`.
- [x] [T016] Build variants one by one (`.\gradlew.bat assembleMobileGoogleDebug`, then `.\gradlew.bat assembleTvGoogleDebug`) and verify zero errors.
- [x] [T017] Update `CHANGELOG.md` with a single batched entry under `## [2.3.3]` (no version bump).
- [x] [T018] Run `python -u translate_strings.py verify` to sync translations for all new English strings.
