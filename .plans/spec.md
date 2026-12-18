# Specification: MPV Pro Parity & Power-User Enhancements (mpv-android / mpvRx / REX-Player / Mpv-infinity)

## Overview
Align UFM's MPV Pro Engine with best-in-class Android MPV players (`mpv-android`, `mpvRx`, `REX-Player`, `Mpv-infinity`) by fixing shader + zero-copy hardware decoding compatibility, adding high-value rendering and playback features (interpolation, quality/battery profiles, audio pitch correction, HDR peak control, built-in Anime4K presets, and custom `mpv.conf` editing), and maintaining full Mobile & Android TV parity.

## Platform & Flavour Scope
- **Platforms:** Both (Android Mobile & Android TV)
- **Store Flavours:** All (Google Play, Amazon Appstore, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (Media Player & Media Player Settings)

## User Stories
- As a power user enabling Anime4K or custom GLSL shaders, I want the player to automatically use copy-back hardware decoding (`HW+`) when shaders are active so shaders don't fail or get disabled under zero-copy `HW` decoding.
- As a user with a 60Hz/120Hz phone or TV, I want an optional **Smooth Motion (Frame Interpolation)** toggle so 24fps/30fps movies pan smoothly without judder.
- As a user on a battery-constrained phone or budget TV box, I want a **Rendering Quality Profile** (`Fast / Battery`, `Balanced`, `High Quality`) so I can trade off GPU shader/scaler cost vs. visual sharpness and thermals.
- As an anime or enthusiast user, I want built-in **Anime4K** presets (alongside custom `.glsl`/`.hook` import) so I can enable upscaling in one tap without hunting for external shader files.
- As an advanced MPV user, I want an optional **Custom `mpv.conf` Editor** in Media Player Settings (with Reset to Default) so I can fine-tune MPV options directly.
- As an Android TV user, I want every new toggle, preset selector, and dialog to follow UFM's D-pad focus (yellow focus highlight + dark text/icons), selected-state, and unfocused frosted-glass readability standards.

## Functional Requirements
- **FR-01: Shader-Safe Hardware Decoding (`HW+` Auto-Switch):** When custom shaders or Anime4K presets are enabled and Decoder Mode is `Auto` (or `HW`), MPV Pro must automatically use copy-back hardware decoding (`HW+`) for that session so GPU shader hooks can access decoded frames without failing.
- **FR-02: Smooth Motion (Frame Interpolation):** Add an opt-in **Smooth Motion / Interpolation** toggle (off by default) in Video Tuning / Quick Menu / Media Player Settings to smooth frame pacing on 60Hz/120Hz displays.
- **FR-03: Rendering Quality Profile:** Add a **Quality Profile** setting (`Fast`, `Balanced`, `High Quality`) controlling scaler/HDR compute overhead (e.g., disabling heavy HDR peak computation on `Fast` for thermal/battery efficiency on mobile and budget TV boxes).
- **FR-04: Audio Pitch Correction:** Preserve natural audio pitch when changing playback speed (enabled by default, with an optional toggle in Audio Tuning / Settings).
- **FR-05: Built-in Anime4K Shader Presets:** Bundle MIT-licensed Anime4K presets (e.g., `Fast`, `Balanced`, `High`) inside the Shader Manager so users can activate upscaling with one tap, alongside custom `.glsl`/`.hook` file imports.
- **FR-06: Custom `mpv.conf` Editor:** Provide an advanced **Edit `mpv.conf`** dialog in Media Player Settings (persisted to the existing MPV config directory, with input validation and a **Reset** action) for power users.
- **FR-07: Settings Backup & Android TV Compliance:** Register all new preferences in Settings Backup/Restore, and ensure all Mobile and Android TV UI controls meet D-pad focus, selected-state, and unfocused frosted-glass readability standards (respecting Colorblind Palette).

## Non-Functional Requirements
- **NFR-01: Licensing & Store Compliance:** Any bundled shaders (e.g., Anime4K) must be MIT/BSD/Apache-2.0/LGPL compatible with GPLv3 and F-Droid/Google Play/Amazon policies, with attribution in Open Source Licenses.
- **NFR-02: Safe `mpv.conf` Handling:** Invalid or malformed lines in user `mpv.conf` must never crash the player or trigger a permanent MPV Pro device lockout.
- **NFR-03: Plain-JUnit Compatibility:** Any new enum/helper/codec types must remain free of `android.util.Log`.

## Edge Cases & Error States
- **Thermal / Low-End Device with Interpolation or High Anime4K:** If a user enables Interpolation or High Anime4K on a low-end TV box, they can immediately switch back to `Fast` profile or disable shaders in Quick Menu without restarting the app.
- **Shaders Enabled on Unsupported Driver:** If a shader still fails to compile at runtime, only shaders are disabled for that stream (never banning MPV Pro).
- **Malformed `mpv.conf`:** If user-edited `mpv.conf` causes MPV initialization failure, automatically fall back to clean defaults with a clear toast and keep the editor accessible so the user can fix or reset it.

## Out of Scope
- Integrating external third-party media servers (`Jellyfin`, `Seerr`) or `yt-dlp` video downloading.
- AI-powered cloud subtitle translation APIs.
- Rewriting UFM's XML/View UI in Jetpack Compose.

## Success Criteria
- [ ] Enabling Anime4K or custom shaders in `Auto` / `HW` decoder mode automatically uses `HW+` (`mediacodec-copy`) without shader hook failures.
- [ ] Smooth Motion (Interpolation), Rendering Quality Profile (`Fast`/`Balanced`/`High`), Audio Pitch Correction, built-in Anime4K presets, and Custom `mpv.conf` editor work on both Mobile and Android TV.
- [ ] All new preferences survive Settings Backup & Restore and sync across all 18 languages.
- [ ] Android TV dialogs and settings rows pass D-pad focus, selected-state, and unfocused readability checks.
