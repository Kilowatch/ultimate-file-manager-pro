# Implementation Plan: mpvRx-Level Video Player Upgrade (Dual-Engine)

## Goals
Deliver all 27 Functional Requirements (FR-01 – FR-27), 5 Non-Functional Requirements (NFR-01 – NFR-05), and all 8 Success Criteria in [spec.md](file:///F:/Share/UFM/.plans/spec.md):
- Add a selectable **MPV Pro Engine** (`libmpv` 0.41.0 + `libass` 0.17.5, dynamically linked against UFM's existing bundled **FFmpeg 8.1.2** `.so` binaries) alongside the existing **Standard Engine** (`Media3 / ExoPlayer`), with mid-playback engine switching and automatic fallback on unsupported ABIs/GPUs.
- Preserve existing audio-only playback, MediaSession notifications, Mini-Player, SVG animations, and `TwinWindowPlayerFragment` with zero regression.
- Implement full mpvRx-level features across Mobile and Android TV (all 3 store flavours: Google Play, Amazon, FOSS): HW/HW+/SW decoding, full `libass` ASS/SSA & dual subtitles, audio/subtitle delay sync, chapters, per-video auto-resume & Playback History, pinch-to-zoom/pan, aspect/crop modes, screen & orientation lock, hold-for-2x & granular speed, frame stepping, A-B loop, video/subtitle screenshot capture, picture adjustments, HDR tone-mapping, debanding, custom `.glsl` shaders, volume boost `>100%`, multi-band audio EQ, customizable player controls, sleep timer, and Settings Backup & Restore.
- Enforce Android 15+ / Google Play **16 KB ELF page-size alignment (`0x4000`)**, zero `--enable-nonfree` components, GPLv3/LGPL/ISC license attribution, policy date sync (**November 2026 → December 2026**), and full `UFMStandard` Android TV D-pad & Focused/Selected/Unfocused readability compliance.

---

## Architecture Overview

### 1. Dual-Engine Strategy (`VideoPlaybackEngine`)
Instead of duplicating `UFMPlayerActivity` (3,425 lines), we extract a clean playback engine boundary (`VideoPlaybackEngine`) inside `viewer/engine/` while keeping `UFMPlayerActivity` as the single unified Mobile + Android TV player UI host:

```mermaid
flowchart TD
    UI["UFMPlayerActivity (Mobile & TV UI, Gestures, Sheets, PiP)"]
    UI --> Facade["VideoPlaybackEngine (Interface)"]
    Facade -->|"Standard Engine / Audio / Fallback"| Std["StandardVideoEngine (UFMPlaybackService + Media3 ExoPlayer + PlayerView)"]
    Facade -->|"MPV Pro Engine (Video)"| Mpv["MpvVideoEngine (MpvNativeBridge + libmpv_jni.so + SurfaceView)"]
    Mpv -->|"Local & SAF"| FD["Direct path / fd:// (ParcelFileDescriptor)"]
    Mpv -->|"SMB / SFTP / FTP / WebDAV / DLNA / RClone"| Proxy["NetworkHttpProxyServer (127.0.0.1 HTTP Range)"]
    Mpv --> Native["libmpv.so + libass.so (16 KB aligned)"]
    Native --> FFmpeg["Existing app/src/main/jniLibs/*/libav*.so (FFmpeg 8.1.2)"]
    Std -->|"Unchanged"| Audio["Audio-only / Mini-Player / SVG / TwinWindowPlayerFragment"]
```

- **Shared FFmpeg Linking (NFR-02):** UFM already ships FFmpeg 8.1.2 (`libavcodec.so`, `libavformat.so`, `libavfilter.so`, `libavutil.so`, `libswscale.so`, `libswresample.so` — ~23 MB/ABI) for `arm64-v8a` and `armeabi-v7a` in `app/src/main/jniLibs/`. `libmpv.so` and `libass.so` are compiled with NDK 28.2 (`-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384`, no `--enable-nonfree`) and linked dynamically against those exact FFmpeg `.so` SONAMEs — adding only ~5–8 MB/ABI with zero duplicate FFmpeg libraries and zero changes to `rclone.aar`.
- **ABI & GPU Fallback:** On ABIs without native `libmpv.so` (`x86`/`x86_64` emulators) or if `libmpv` fails to initialize an OpenGL/Vulkan surface on a quirky TV box, `MpvNativeBridge.isAvailable()` / `MpvVideoEngine` cleanly falls back to `StandardVideoEngine` and shows an explanatory toast.
- **Network & SAF Streaming on MPV:**
  - Network/cloud shares (`networkShare != null` or SAF-backed online shares) register with `NetworkHttpProxyServer.register(...)` (`NetworkHttpProxyServer.kt:285-312`), giving `libmpv` a seekable `http://127.0.0.1:<port>/...` Range stream with zero custom protocol plugins.
  - Local SAF `content://` URIs open a read-only `ParcelFileDescriptor` and pass `fd://<fd>` (or `fdclose://<fd>`) directly to `libmpv`.
- **Mid-Playback Engine Switching:** Captures `{positionMs, playbackSpeed, isPlaying, activeAudioIndex, activeSubIndex}`, cleanly releases/detaches the active engine, attaches the target engine's surface (`playerView` vs `mpvSurfaceView`), reloads the current `QueueItem`, and seeks to `positionMs`.

### 2. UI / Dialog Architecture (`UFMStandard` Compliant)
All new in-player panels follow the established `VideoInfoDialogFragment` / `SubtitleStyleDialog` pattern:
- **Mobile:** `BottomSheetDialogFragment` (`@drawable/bg_bottom_sheet_glass`, drag handle, `STATE_EXPANDED`, `skipCollapsed = true`, fading vertical scrollbar).
- **Android TV:** Centered `DialogFragment` (`@drawable/bg_dialog_glass`, transparent window, `650–720dp` width, D-pad `-`/`+` steppers instead of touch-only `SeekBar`s, `@drawable/selector_tv_button_yellow` / `@drawable/selector_tv_button` + `@color/tv_button_text_selector`, `TvFocusHelper` + `ColorblindPalette` compliance, explicit `requestFocus()` on open, and `onDismissCallback` to restore player controls focus).

### 3. Data Persistence Strategy
- **Preferences:** Extend existing `PlayerPreferencesManager.kt` (`"ufm_player_prefs"`, already registered in `SettingsBackupManager.kt` at L285 and L633) so every new preference automatically participates in Settings Backup & Restore.
- **Playback History:** Dedicated isolated Room database `PlaybackHistoryDatabase` (`ufm_playback_history.db`, `version = 1`, `exportSchema = false`), matching UFM's per-feature Room pattern (`DownloadDatabase`, `BookmarkDatabase`) so existing databases are never disturbed.
- **Custom GLSL Shaders:** Stored in `File(context.filesDir, "mpv_shaders/")`, indexed in `ufm_player_prefs` as an ordered JSON manifest, and exported/restored as base64 `"shader_files"` in `SettingsBackupManager.kt` (matching the existing `"icon_files"` pattern at L544–568 & L941–962 with path-traversal validation).

---

## Files to Create

### Native Build & JNI Bridge (`libmpv` + `libass`)
#### `scripts/build_mpv_android.sh` — Reproducible NDK 28.2 cross-compile script
- **What:** Builds `freetype`, `fribidi`, `harfbuzz`, `libass` (0.17.5, ISC), and `libmpv` (0.41.0, LGPLv2.1+ `-Dgpl=false`, zero nonfree) for `arm64-v8a` and `armeabi-v7a` against UFM's existing `app/src/main/jniLibs/<abi>/libav*.so` (FFmpeg 8.1.2) and `app/src/main/cpp/ffmpeg_include/`.
- **Key details:** Enforces `-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384` on every `.so`, strips debug bloat (`-s` or keeps separate unstripped copy), outputs `libmpv.so` and `libass.so` into `app/src/main/jniLibs/<abi>/` and headers into `app/src/main/cpp/mpv_include/`, and verifies all `LOAD` segments have `Align = 0x4000` via `llvm-readelf -l`.

#### `app/src/main/cpp/mpv_jni.cpp` — Thin C++ JNI bridge (`libmpv_jni.so`)
- **What:** Bridges `libmpv` C API (`mpv/client.h`, `mpv/render.h`) to Kotlin `MpvNativeBridge`.
- **Key details:** Exposes `nativeCreate`, `nativeInit`, `nativeAttachSurface(Surface)`, `nativeDetachSurface()`, `nativeCommand(Array<String>)`, `nativeSetOptionString`, `nativeSetPropertyString`, `nativeGetPropertyString`, `nativeObserveProperty`, `nativeDestroy`, plus a dedicated native event-loop thread forwarding `MPV_EVENT_PROPERTY_CHANGE`, `MPV_EVENT_END_FILE`, `MPV_EVENT_FILE_LOADED`, `MPV_EVENT_LOG_MESSAGE` (for shader compile errors) to Kotlin callbacks with proper `AttachCurrentThread` / `DetachCurrentThread` cleanup.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvNativeBridge.kt` — Kotlin JNI wrapper
- **What:** Loads `mpv_jni` (and dependency order `avutil`, `swresample`, `swscale`, `avcodec`, `avformat`, `avfilter`, `ass`, `mpv`, `mpv_jni`), catches `UnsatisfiedLinkError` cleanly for `isAvailable()`, and dispatches native events onto registered listeners.
- **Key details:** Keep pure-Kotlin property/state parsing helpers free of `android.util.Log` so unit tests run cleanly on plain JUnit.

### Dual-Engine Playback Abstraction (`viewer/engine/`)
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/VideoPlaybackEngine.kt` — Unified engine interface & models
- **What:** Defines `VideoEngineType` (`MPV_PRO`, `STANDARD`), `DecoderMode` (`AUTO`, `HW`, `HW_PLUS`, `SW`), `AspectMode` (`FIT`, `FILL`, `STRETCH`, `ORIGINAL`, `RATIO_16_9`, `RATIO_4_3`, `RATIO_21_9`), `HdrToneMappingMode` (`AUTO`, `CLIP`, `REINHARD`, `HABLE`, `BT_2390`), `ChapterInfo`, `PlayerTrackInfo`, `PictureSettings`, `EqPreset`, and the `VideoPlaybackEngine` contract.
- **Key details:** Methods for lifecycle, media loading (local/SAF/network), seek, play/pause, speed, decoder mode, audio/subtitle tracks & dual subtitles, audio/sub delay sync, chapters, zoom/pan/aspect, frame-step, A-B loop, screenshot capture, picture/HDR/deband/shader tuning, volume boost `>100%`, and multi-band EQ.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/StandardVideoEngine.kt` — Media3/ExoPlayer adapter
- **What:** Implements `VideoPlaybackEngine` delegating to `UFMPlaybackService` + `ExoPlayer` + `PlayerView`, plus Android `LoudnessEnhancer` (volume boost >100%) and `android.media.audiofx.Equalizer` bound to `player.audioSessionId`, `PixelCopy` screenshots, view-transform zoom/pan, and polling-based A-B loop.
- **Key details:** Gracefully reports unsupported MPV-only capabilities (`supportsShaders = false`, `supportsDualSubtitles = false`, `supportsHdrToneMapping = false`) so UI disables or badges them cleanly.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt` — `libmpv` + `libass` engine implementation
- **What:** Implements `VideoPlaybackEngine` using `MpvNativeBridge` + `SurfaceView`, managing `AudioManager` focus, `ACTION_AUDIO_BECOMING_NOISY` headset unplug pause, `MediaSession` metadata/transport callbacks, `NetworkHttpProxyServer` registration for network/cloud shares, and `ParcelFileDescriptor` lifecycle for SAF URIs.
- **Key details:** Maps all mpv properties (`hwdec`, `sid`, `secondary-sid`, `sub-add`, `audio-delay`, `sub-delay`, `chapter-list`, `video-zoom`, `video-pan-x/y`, `panscan`, `video-aspect-override`, `speed`, `ab-loop-a/b`, `brightness`, `contrast`, `saturation`, `gamma`, `hue`, `tone-mapping`, `deband`, `glsl-shaders`, `volume`, `af=lavfi=[equalizer=...]`, `screenshot-to-file`). Detects surface/init failure and fires `onEngineFallbackRequired(reason)`.

### Playback History & Auto-Resume (`viewer/history/`)
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/history/PlaybackHistoryEntity.kt` — Room entity
- **What:** `@Entity(tableName = "playback_history")` storing `mediaKey` (PK: normalized path or `shareId::remotePath`), `title`, `path`, `shareId`, `remotePath`, `isVideo`, `lastPositionMs`, `durationMs`, `lastPlayedAt`, `completed`, `thumbnailPath`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/history/PlaybackHistoryDao.kt` — Room DAO
- **What:** Queries for `getAllRecent(limit)`, `getByKey(mediaKey)`, `upsert(entity)`, `deleteByKey(mediaKey)`, `clearAll()`, and `pruneOlderThan(cutoffMs)`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/history/PlaybackHistoryDatabase.kt` — Isolated Room DB
- **What:** Dedicated Room database `"ufm_playback_history.db"` (`version = 1`, `exportSchema = false`, `@Volatile` singleton, matching `DownloadDatabase.kt`).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/history/PlaybackHistoryRepository.kt` — Business logic & resume rules
- **What:** Pure-Kotlin resume decision helper (`shouldResume(positionMs, durationMs, resumeMode)` — marks completed at `>= 95%`, ignores `< 5s`), plus suspend CRUD wrappers respecting `PlayerPreferencesManager.isPlaybackHistoryEnabled()`.

### Shaders, Sleep Timer & Layout Customization (`viewer/tools/`)
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/tools/ShaderManager.kt` — Custom `.glsl` shader storage & validation
- **What:** Imports `.glsl` files via SAF/file picker into `File(context.filesDir, "mpv_shaders/")`, validates UTF-8 text & size limit (`<= 512 KB`), persists ordered `List<ShaderEntry>` (id, name, filename, enabled) in `ufm_player_prefs`, builds the colon-separated `glsl-shaders` list for MPV, and supports `disableAll()` + auto-disable on compile error.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/tools/SleepTimerManager.kt` — Sleep timer state & countdown
- **What:** Manages countdown presets (`15m`, `30m`, `45m`, `60m`, `END_OF_MEDIA`, `CUSTOM`), emits remaining-time ticks for the player overlay badge, triggers graceful pause + `FLAG_KEEP_SCREEN_ON` release on expiry, and cancels cleanly on manual player exit.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/tools/PlayerButtonConfig.kt` — Customizable button registry
- **What:** Defines all toggleable/reorderable player action IDs (Engine, Decoder, Chapters, Delay Sync, Aspect, Speed, Frame Step, A-B Loop, Screenshot, Video Tuning, Audio Tuning, Shaders, Sleep Timer, History, Screen Lock, Rotate, Audio Track, Subtitles, Info, Shuffle, Repeat, Playlist) with separate persisted configs for `PORTRAIT`, `LANDSCAPE`, and `TV`, enforcing lockout protection (Back, Play/Pause, More/Settings Menu, and Screen Unlock cannot be hidden).

### In-Player Adaptive Sheets & Dialogs (`viewer/dialogs/`)
Each uses the `VideoInfoDialogFragment` / `SubtitleStyleDialog` dual-layout pattern (Mobile `BottomSheetDialog` + TV `DialogFragment` with `UFMStandard` glass styling, D-pad steppers, and `TvFocusHelper` / `ColorblindPalette` compliance):

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerQuickMenuDialog.kt` (+ `dialog_player_quick_menu.xml`, `dialog_player_quick_menu_tv.xml`)
- **What:** Central mpvRx-style power-user hub accessible from the player overlay: Engine Switch, Decoder Mode (`Auto`/`HW`/`HW+`/`SW`), Aspect Mode, Speed, A-B Loop, Frame Step, Screenshot, Delay Sync, Chapters, Video Tuning, Audio Tuning, Shaders, Sleep Timer, Playback History, and Customize Controls.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/DelaySyncDialog.kt` (+ `dialog_delay_sync.xml`, `dialog_delay_sync_tv.xml`)
- **What:** Real-time Audio Delay & Subtitle Delay controls (`-500ms`, `-50ms`, `+50ms`, `+500ms`, Reset to `0 ms`, clamped to `±10,000 ms`).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/ChapterPickerDialog.kt` (+ `dialog_chapter_picker.xml`, `dialog_chapter_picker_tv.xml`)
- **What:** Scrollable list of embedded video chapters with start timestamps, active-chapter highlight (accent tint + 2dp border unfocused on TV), and one-click seek.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/VideoTuningDialog.kt` (+ `dialog_video_tuning.xml`, `dialog_video_tuning_tv.xml`)
- **What:** Real-time sliders (Mobile) / `-`/`+` D-pad steppers (TV) for Brightness, Contrast, Saturation, Gamma, Hue + HDR Tone-Mapping chips + Debanding toggle + Reset to Defaults.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/AudioTuningDialog.kt` (+ `dialog_audio_tuning.xml`, `dialog_audio_tuning_tv.xml`)
- **What:** Volume Boost slider/stepper (`100%–200%`), Equalizer enable toggle, EQ preset chips (Flat, Bass Boost, Vocal, Cinema, Night, Custom), and 5-band frequency sliders/steppers.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/ShaderManagerDialog.kt` (+ `dialog_shader_manager.xml`, `dialog_shader_manager_tv.xml`)
- **What:** Import `.glsl` file, enable/disable toggle per shader, move up/down reorder, delete, and "Disable All Shaders" safety button.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/SleepTimerDialog.kt` (+ `dialog_sleep_timer.xml`, `dialog_sleep_timer_tv.xml`)
- **What:** Preset chips (`15m`, `30m`, `45m`, `60m`, `End of Video`), custom minutes input, active countdown display, and Cancel/+10m Extend buttons.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlaybackHistoryDialog.kt` (+ `dialog_playback_history.xml`, `dialog_playback_history_tv.xml`)
- **What:** Recent video history list showing progress bar, timestamp, source badge (Local/Network), tap to resume, per-item remove, Clear All confirmation, and missing/offline file handling.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerLayoutCustomizerDialog.kt` (+ `dialog_player_layout_customizer.xml`, `dialog_player_layout_customizer_tv.xml`)
- **What:** Profile selector (Mobile Portrait / Mobile Landscape / Android TV), show/hide switches, up/down reorder buttons, and "Reset to Default Layout".

### Custom SeekBar & New Drawable Icons
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/EnhancedPlayerSeekBar.kt` — Custom `AppCompatSeekBar`
- **What:** Draws chapter tick markers and highlighted A-B loop range directly onto the seek track canvas without breaking standard `SeekBar` accessibility or Android TV D-pad seeking.

#### New Vector Icons (`app/src/main/res/drawable/ic_player_*.xml`)
- **What:** `ic_player_engine.xml`, `ic_player_aspect.xml`, `ic_player_lock.xml`, `ic_player_unlock.xml`, `ic_player_rotate.xml`, `ic_player_ab_loop.xml`, `ic_player_screenshot.xml`, `ic_player_tuning.xml`, `ic_player_eq.xml`, `ic_player_shaders.xml`, `ic_player_sleep_timer.xml`, `ic_player_history.xml`, `ic_player_chapters.xml`, `ic_player_frame_step.xml`, `ic_player_more.xml`.
- **Key details:** Every new `ic_*.xml` will be registered in all required locations per `CLAUDE.md` Icon Registration Checklist (`IconCustomizationManager.kt`, `IconCustomizationActivity.kt`, `IconPackExportActivity.kt`, `strings.xml`, and `SettingsActivity.kt` where used as a settings card icon).

---

## Files to Modify

### Native Build, Gradle & ProGuard
#### `app/src/main/cpp/CMakeLists.txt` (L44–77, L195+)
- **What:** Add `-Wl,-z,max-page-size=16384` to `ffmpeg_jni` (matching `raw`/`raw_jni` at L175–177), and add the `mpv_jni` target (`mpv_jni.cpp`) for `arm64-v8a` and `armeabi-v7a` importing `libmpv.so` and `libass.so` from `../jniLibs/${ANDROID_ABI}` with `-Wl,-z,max-page-size=16384`.

#### `app/build.gradle.kts` (L514–559)
- **What:** Ensure `licensee` allows `ISC` SPDX license (for `libass`) if any Gradle metadata is added, and verify `packaging` keeps all `libmpv.so`/`libass.so`/`libmpv_jni.so` cleanly aligned (`useLegacyPackaging = false` / default uncompressed 16 KB alignment).

#### `app/proguard-rules.pro` (L360–365)
- **What:** Add surgical JNI keep rules (no blanket wildcards):
  - `-keepclasseswithmembernames class za.kilowatch.ultimatefilemanager.viewer.engine.MpvNativeBridge { native <methods>; }` + keep only its JNI callback methods (`onMpvEvent`, `onMpvPropertyString`, `onMpvLog`).
  - Add explicit `-keepclasseswithmembernames` for `FFmpegMediaHelper` native methods as well.

### Player Core, Gestures & Layouts
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` (L100–3425)
- **What:** Wire `VideoPlaybackEngine` (`MpvVideoEngine` vs `StandardVideoEngine`) for video playback while leaving audio-only, MJPEG, and SVG paths intact; add mid-playback engine switching, auto-resume via `PlaybackHistoryRepository`, external/dual subtitle selection in `showTrackSheet()` (L2340–2459), Screen Lock & Orientation Lock state, Sleep Timer countdown badge, A-B loop & chapter markers on `EnhancedPlayerSeekBar`, frame-step/screenshot/tuning/shader/history/layout-customizer dialog triggers, and dynamic button ordering from `PlayerButtonConfig`.
- **Key details:** Update `onPictureInPictureModeChanged()` (L1171–1195) and `onConfigurationChanged()` (L1197–1270) to dismiss open tuning sheets, swap portrait/landscape button configs, and preserve MPV/Standard surface attachment cleanly.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/PlayerGestureController.kt` (L26–291)
- **What:** Add Screen Lock suppression guard, `ScaleGestureDetector` pinch-to-zoom (`1.0x–4.0x`) + zoomed pan drag, and **Hold-for-2x Speed** (on long-press hold, invoke `onHoldSpeedStart()` and on `ACTION_UP`/`ACTION_CANCEL` invoke `onHoldSpeedEnd()`, replacing the old long-press speed sheet trigger which moves to the dedicated Speed button / Quick Menu).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/PlayerGestureOverlayView.kt` & `app/src/main/res/layout/view_player_gesture_overlay.xml`
- **What:** Add sleek pill indicators for Hold-for-2x Speed (`2.0x >>`), Pinch Zoom percentage (`150%` + tap-to-reset), Aspect Mode label, Delay Sync badge, Frame-Step timestamp, Volume Boost (`>100%` accent styling), and Screen Lock unlock button.

#### `app/src/main/res/layout/activity_ufm_player.xml` (L10–441) & `app/src/main/res/layout/activity_ufm_player_tv.xml` (L11–596)
- **What:**
  - Add `SurfaceView` `@+id/mpvSurfaceView` (`visibility="gone"`) directly alongside `@+id/playerView`.
  - Swap `SeekBar` `@+id/seekBar` to `EnhancedPlayerSeekBar`.
  - Add top-bar status badges (active engine pill, sleep timer countdown pill, A-B loop pill) and Quick Menu / Screen Lock / Rotate / Customize buttons following `PlayerButtonConfig`.
  - On TV (`activity_ufm_player_tv.xml`), add Quick Menu & Chapter/Tuning dock entries with explicit `nextFocusUp/Down/Left/Right` chains and `@drawable/selector_tv_button_yellow` / `@color/tv_button_text_selector`.

### Settings, Backup & Icons
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt` (L353)
- **What:** Add keys & getters/setters inside `"ufm_player_prefs"` for: `video_engine_type` (`mpv_pro` / `standard`), `decoder_mode` (`auto` / `hw` / `hw_plus` / `sw`), `resume_behavior` (`always` / `ask` / `never`), `hold_speed_multiplier` (default `2.0f`), `volume_boost_enabled` & `volume_boost_max` (`200`), `eq_enabled`, `eq_preset`, `eq_band_levels`, `picture_brightness/contrast/saturation/gamma/hue`, `hdr_tone_mapping_mode`, `deband_enabled`, `screenshot_include_subtitles`, `playback_history_enabled`, `player_buttons_portrait/landscape/tv`, and `mpv_shaders_manifest`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt` (L149, L767, L1334, L2747, L3255), `activity_settings.xml` (L5227), `activity_settings_tv.xml` (L2871)
- **What:** Add Media Playback settings cards for: **Video Playback Engine** (MPV Pro / Standard), **Video Decoder Mode**, **Resume Playback Behavior**, **Hold-to-Boost Speed**, **Volume Boost (>100%)**, **Playback History** (open history + recording toggle), and **Customize Player Controls** — following `UFMStandard` glass dialogs and TV yellow focus rows.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` (L568, L962)
- **What:** `ufm_player_prefs` is already registered (L285 & L633), so all primitive/JSON prefs back up automatically. Add `"shader_files"` base64 export (after L568) and import (after L962, with strict `..` / leading-`/` path-traversal check) for `File(context.filesDir, "mpv_shaders/")` whenever `"ufm_player_prefs"` is selected.

#### `IconCustomizationManager.kt` (L60–65), `IconCustomizationActivity.kt` (L487–501), `IconPackExportActivity.kt` (L192–198)
- **What:** Register all new `ic_player_*.xml` drawables in the `"media_player"` icon category.

### Localization, Policy & Licenses (November 2026 → December 2026)
#### `app/src/main/res/values/strings.xml`
- **What:** Add all new translatable strings for Dual-Engine settings, player controls, dialogs, toasts, error states, and `icon_media_*` labels (final implementation task runs `python -u translate_strings.py verify`).

#### `app/src/main/res/values/strings_policy.xml` (L9, L105, L264–265) + `values-*/strings_policy.xml`
- **What:** Update `policy_last_updated` (L9) from `Last Updated: November 2026` to `Last Updated: December 2026`, update the Media Player feature summary (L105), and add `libmpv` (0.41.0, LGPLv2.1+/GPLv2+) and `libass` (0.17.5, ISC) entries to `tc_opensource` (before L265). Per the **String Updates & Translation Cleanup Rule**, delete modified keys (`policy_last_updated`, updated `tc_features`/`tc_opensource` entries) from all non-English `app/src/main/res/values-*/strings_policy.xml` files.

#### `WEBSITE/UFMTerms.html` (L1078, L1871), `WEBSITE/UFMPrivacyPolicy.html` (L1101), `URL/UFMTerms.html` (L1078, L1746), `URL/UFMPrivacyPolicy.html` (L1101), `app/src/main/res/raw/licenses.json` (L4328)
- **What:** Update `Last Updated:` badge from `November 2026` (and `April 2026` in `URL/`) to `December 2026`, and add `libmpv` (0.41.0), `libass` (0.17.5), and `FFmpeg` (8.1.2) open-source license entries in Section 07 and `licenses.json`.

---

## Data Model

### Room Entity: `PlaybackHistoryEntity` (`ufm_playback_history.db`, version 1)
| Column | Type | Notes |
|---|---|---|
| `mediaKey` | `String` (PK) | Canonical key: `local::<path>` or `net::<shareId>::<remotePath>` |
| `title` | `String` | Display filename/title |
| `path` | `String` | Local path or SAF URI |
| `shareId` | `String?` | Network share ID (`null` for local) |
| `remotePath` | `String?` | Remote path on share |
| `lastPositionMs` | `Long` | Last saved playback position |
| `durationMs` | `Long` | Total media duration |
| `completed` | `Boolean` | `true` when `lastPositionMs >= 0.95 * durationMs` |
| `lastPlayedAt` | `Long` | Epoch ms for descending sort |

### JSON Models in `ufm_player_prefs`
- `ShaderEntry(id: String, name: String, fileName: String, enabled: Boolean, order: Int)`
- `PlayerButtonSlot(actionId: String, visible: Boolean, order: Int)` (stored per profile: `portrait`, `landscape`, `tv`)

---

## Dependencies
- **`libmpv` 0.41.0** (LGPLv2.1+ with `-Dgpl=false`, zero `--enable-nonfree`) — core video playback, HW/HW+/SW decoding, HDR tone-mapping, debanding, custom GLSL shaders, frame-exact stepping, A-B loop, audio/sub delay, chapters.
- **`libass` 0.17.5** (ISC License) + statically linked `freetype`, `harfbuzz`, `fribidi` — full ASS/SSA styled subtitle rendering with embedded fonts and dual subtitles.
- **Existing FFmpeg 8.1.2** (`app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/libav*.so`) — shared dynamically by both `ffmpeg_jni` and `libmpv.so` (zero duplication).
- **Existing AndroidX Media3 1.10.1 & Room** — retained unchanged for `StandardVideoEngine`, audio-only playback, Mini-Player, `TwinWindowPlayerFragment`, and `PlaybackHistoryDatabase`.

---

## Test Plan
- **Unit Tests (Plain JUnit, zero `android.util.Log`):**
  - `PlaybackHistoryRepositoryTest`: auto-resume thresholds (`< 5s` ignored, `>= 95%` marks completed, `Always`/`Ask`/`Never` modes).
  - `PlayerButtonConfigTest`: serialization, reordering, profile isolation (Portrait/Landscape/TV), and lockout protection (Back/PlayPause/Menu/Unlock cannot be hidden).
  - `DelaySyncAndLoopMathTest`: ±50 ms stepping, ±10 s clamping, A-B loop swap when `B < A`, reset per track.
  - `ShaderManagerTest`: `.glsl` validation, size guard, ordered colon-list generation, `disableAll()`, path-traversal rejection.
  - `SleepTimerManagerTest`: countdown ticks, End-of-Video trigger, cancel on exit.
- **Native & Build Verification:**
  - Verify `llvm-readelf -l` reports `Align = 0x4000` on every `LOAD` segment of `libmpv.so`, `libass.so`, `libmpv_jni.so`, and `libffmpeg_jni.so` for `arm64-v8a`.
  - Build release variants (`assembleMobileGoogleRelease`, `assembleTvGoogleRelease`, `assembleMobileFossRelease`) and run `r8-analyzer` to confirm Optimization/Obfuscation/Shrinking scores remain `>80%`.
- **On-Device Functional & UI Verification (Mobile + Android TV):**
  - FR-01–FR-03: Engine toggle in Settings & mid-playback switch at same timestamp; local, SAF, and SMB/cloud playback; audio-only, Mini-Player, SVG, and Twin Window regression check.
  - FR-04–FR-08: HW/HW+/SW decode switch, ASS/SSA styled & dual subtitles, external subtitle load, audio/sub delay sync, chapter markers & picker, auto-resume.
  - FR-09–FR-15: Pinch-to-zoom/pan, all 7 aspect modes, screen & orientation lock, hold-for-2x & granular speed, frame step, A-B loop highlight, screenshot capture.
  - FR-16–FR-20: Picture sliders, HDR tone-mapping, debanding, custom Anime4K `.glsl` shader import/toggle & malformed-shader recovery, volume boost `>100%`, 5-band EQ.
  - FR-21–FR-27: Button layout customizer, sleep timer, playback history (including deleted/offline file handling), Settings Backup/Restore round-trip (including `.glsl` shaders), policy "December 2026" & licenses verification, and full Android TV D-pad + Focused/Selected/Unfocused visual check (including Colorblind Palette).

---

## Risks & Mitigations
- **Risk 1: FFmpeg 8.1.2 ABI/SONAME mismatch when building `libmpv.so`.** → *Mitigation:* `scripts/build_mpv_android.sh` compiles `libmpv` directly against UFM's exact `app/src/main/cpp/ffmpeg_include/` headers and `app/src/main/jniLibs/<abi>/libav*.so` binaries, and verifies `NEEDED` entries with `llvm-readelf -d`.
- **Risk 2: 16 KB page-size rejection on Google Play / Android 15+.** → *Mitigation:* Pass `-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384` in both `build_mpv_android.sh` and `CMakeLists.txt` (`mpv_jni` and `ffmpeg_jni`), and assert `0x4000` alignment in the build script.
- **Risk 3: OpenGL/Vulkan surface crashes on low-end Android TV boxes.** → *Mitigation:* Default MPV `vo=gpu` + `gpu-context=android` with `hwdec=auto-safe`, wrap native init/surface attach in error handling, and automatically fall back to `StandardVideoEngine` with a user toast on init failure.
- **Risk 4: Long-press conflict between Hold-for-2x and existing Speed Sheet.** → *Mitigation:* Move the granular Speed Sheet trigger to the dedicated Speed control / Quick Menu button so long-press on the video surface is cleanly dedicated to Hold-for-2x (with configurable multiplier) and suppressed during Screen Lock.
- **Risk 5: R8 stripping JNI callbacks or bloating DEX.** → *Mitigation:* Use surgical `-keepclasseswithmembernames` rules for `MpvNativeBridge` native methods and its 3 JNI callback methods only (zero blanket wildcards), verified with `r8-analyzer`.
- **Risk 6: `x86` / `x86_64` emulators lacking `libmpv.so`.** → *Mitigation:* `MpvNativeBridge.isAvailable()` catches `UnsatisfiedLinkError` and transparently routes playback to `StandardVideoEngine`.
