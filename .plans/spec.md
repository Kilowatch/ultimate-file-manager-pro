# Specification: MPV Pro Engine Cross-Device Reliability & Modern Rendering

## Overview
Fix the MPV Pro video playback engine so hardware-accelerated playback (`HW` / `HW+`) and modern rendering work reliably across Android Mobile and Android TV devices (including Samsung Exynos/Snapdragon, MediaTek/Mali, Qualcomm Adreno, and TV boxes), instead of misclassifying capable devices as permanently unsupported. Add support for modern rendering backends (`gpu-next`, Vulkan, OpenGL ES) with automatic per-file and per-device capability fallback while keeping the Standard engine as the default out of the box.

## Platform & Flavour Scope
- **Platforms:** Both (Android Mobile & Android TV)
- **Store Flavours:** All (Google Play, Amazon Appstore, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (Media Player & Media Player Settings)

## User Stories
- As a Mobile or Android TV user on a Samsung, Pixel, MediaTek, or Qualcomm device, I want to select and use the MPV Pro engine with hardware decoding (`Auto`, `HW`, `HW+`) so I can play high-bitrate videos with external subtitles, dual subtitles, external audio tracks, and custom shaders.
- As a user whose device has driver quirks with zero-copy hardware decoding or Vulkan/next-gen rendering, I want the player to automatically fall back to copy-mode hardware decoding, software decoding, or OpenGL ES / legacy GPU output for that stream rather than permanently locking me out of MPV Pro.
- As an enthusiast user, I want to choose between modern rendering (`gpu-next` with Vulkan or OpenGL ES) and compatible rendering (`gpu` with OpenGL ES) in Media Player Settings so I can use features like Anime4K shaders and HDR tone mapping where my hardware supports it.
- As an Android TV user navigating with a D-pad, I want all new or updated engine, decoder, and renderer settings controls to have clear focus, selection, and unfocused readability states.

## Functional Requirements
- **FR-01: Hardware Decoding Availability Across Devices:** MPV Pro hardware decoding (`HW` zero-copy and `HW+` copy-back) must be genuinely functional on capable Android devices (API 26+) for common codecs (H.264, HEVC, VP8, VP9, AV1, MPEG-4, MPEG-2), rather than failing due to missing hardware decoder support in the bundled media stack.
- **FR-02: Never Permanently Ban Capable Devices:** A single stream's hardware-decoder failure, codec incompatibility, or transient rendering error must NEVER permanently disable MPV Pro on a device where native playback libraries load and initialize successfully.
  - Permanent unavailability is reserved strictly for devices where native libraries cannot load on the device ABI/architecture.
  - Users previously marked "unsupported" by earlier app versions must automatically have MPV Pro re-enabled on upgrade if their native libraries load.
- **FR-03: Graceful Per-Stream Fallback Chain:** When a stream fails to open or decode in MPV Pro, the player must follow a predictable per-stream fallback chain without altering the user's global engine preference:
  1. Hardware zero-copy (`HW`) → Hardware copy-back (`HW+`) (when in `Auto` mode)
  2. Hardware decoding → Software decoding (`SW`) for that stream
  3. If MPV Pro still cannot render or decode the stream, fall back to the Standard engine for that stream only, with a clear user-facing explanation.
- **FR-04: Modern Rendering Backend & Graphics API Selection:** Support both modern (`gpu-next`) and compatible (`gpu`) video output modes, and both Vulkan and OpenGL ES graphics APIs (where supported by the device), with an `Auto` mode that selects the best safe combination and falls back automatically if Vulkan or `gpu-next` fails to initialize on a device/driver.
- **FR-05: Per-Chipset & Device-Quirk Resilience:**
  - Support zero-copy hardware decoding on devices with compliant Android surface buffers (Qualcomm Adreno, modern Mali/Exynos) while cleanly falling back to copy-back or `gpu` OpenGL ES on devices/drivers exhibiting black/green screens, 10-bit shader artifacts, or frame-pacing drops (older Mali, budget Android TV boxes).
  - Preserve full 16 KB memory page-size alignment across all bundled native libraries for Android 15+ devices (including modern Samsung Galaxy devices).
  - Support low-latency native audio output (`AAudio` on Android 8.1+, with `AudioTrack` and `OpenSL ES` fallbacks).
- **FR-06: Local, SAF, and Network Stream Compatibility:** MPV Pro must reliably play local storage files, Storage Access Framework (`content://`) URIs, and network/cloud streams (via seekable local proxy), as well as load external subtitle and external audio files from local, SAF, and network sources.
- **FR-07: Default Engine Policy:** Keep the Standard engine as the default for new installations; MPV Pro remains opt-in via Media Player Settings or the in-player quick menu.
- **FR-08: Android TV UI & Focus Compliance:** Any new or updated options in Media Player Settings or player quick-menu dialogs on Android TV must follow the standard D-pad focus highlight (yellow focus fill with high-contrast dark text/icons, respecting Colorblind Palette), visible selected/checked indicator when unfocused, and readable frosted-glass unfocused state with bright white text/icons.

## Non-Functional Requirements
- **NFR-01: Licensing & Store Compliance:** All bundled native components must remain LGPL-2.1+ / ISC / GPLv3 compatible with zero non-free components, suitable for Google Play, Amazon Appstore, and FOSS/F-Droid builds.
- **NFR-02: 16 KB Page Alignment:** Every native shared library for 64-bit ARM must remain 16 KB ELF-aligned.
- **NFR-03: Startup & Switch Responsiveness:** Switching engines or falling back mid-playback must preserve playback position, speed, and play/pause state without freezing the UI thread.
- **NFR-04: Diagnostic Visibility:** Playback failures and active decoder/renderer modes must be inspectable in logs/technical details so device-specific issues can be diagnosed without guesswork.

## Edge Cases & Error States
- **Unsupported Codec on Specific Device:** A device supports H.264/HEVC in hardware, but encounters an AV1 or 10-bit stream without hardware support → falls back to `SW` or Standard for that file only, without banning MPV Pro.
- **Broken Vulkan Driver (e.g., older Mali / budget TV box):** User selects `Auto` or Vulkan fails to create a context → falls back cleanly to OpenGL ES without crashing or black-screening.
- **Rapid Track Skip / Surface Destroy During Rotation or PiP:** Surface destruction/recreation or rapid next/previous track switching while a stream or probe is initializing must not leak file descriptors, leave stale proxy sessions, or trigger false fallback bans.
- **Network Share Buffering:** Slow SMB/FTP/WebDAV/Cloud streams taking longer than 6 seconds to buffer initial headers must not be misclassified as a dead hardware decoder.
- **Upgrade from v2.3.3:** Devices that were marked unsupported in v2.3.3 must automatically clear that stale flag on startup/settings open if native libraries are available.

## Out of Scope
- Adding external subtitle file or external audio stream loading to the Standard (Media3) engine.
- Making MPV Pro the default engine for all users out of the box.
- Changing non-player file browser features or adding new network protocols.

## Success Criteria
- [ ] MPV Pro plays local, SAF (`content://`), and network-proxied video files with hardware decoding (`HW` / `HW+`) active on capable Android Mobile and Android TV devices (including Samsung devices).
- [ ] MPV Pro is never permanently disabled on a device where native libraries load successfully; per-file failures fall back cleanly without locking out settings.
- [ ] Users previously locked out in v2.3.3 automatically regain access to MPV Pro without clearing app data.
- [ ] `gpu-next` and Vulkan (where device-supported) work alongside `gpu` + OpenGL ES fallback, including custom shaders (e.g., Anime4K), HDR tone mapping, and external subtitle/audio tracks.
- [ ] All bundled 64-bit native libraries pass 16 KB page-size alignment verification.
- [ ] Android TV Media Player Settings and quick-menu controls pass D-pad focus, selected-state, and unfocused readability checks.
