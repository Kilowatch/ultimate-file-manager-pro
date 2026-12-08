# Specification: mpvRx-Level Video Player Upgrade (Dual-Engine)

## Overview
Upgrade Ultimate File Manager Pro's built-in Media Player into a true **mpvRx-level video player** using a **Dual-Engine** approach: keep the existing lightweight **Standard Engine** intact (for audio-only playback, Mini-Player, SVG animations, Twin Window inline playback, and fallback compatibility) while adding a selectable **MPV Pro Engine** (powered by `libmpv` and `libass`, sharing UFM's existing FFmpeg libraries to avoid duplicate binary bloat). This delivers desktop-grade codec and styled subtitle fidelity, custom GLSL shaders, native HDR tone-mapping, debanding, power-user playback controls, video/audio tuning, customizable layouts, sleep timer, and playback history across Mobile and Android TV while remaining 100% compliant with Google Play, Amazon Appstore, and FOSS/F-Droid.

## Platform & Flavour Scope
- **Platforms:** Both Mobile (Phone/Tablet) and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** Launches consistently from Standalone, Tabbed, and Twin Window browsers (for Local, SAF, and Network/Cloud media). Existing audio-only playback, Picture-in-Picture, Mini-Player, Twin Window inline playback, and SVG animation paths remain intact on the Standard Engine.

## User Stories
- As a power user watching movies and anime, I want a true `libmpv` + `libass` video engine with HW/HW+/SW decoding, full ASS/SSA styled subtitles (including embedded fonts and typesetting), dual subtitles, real-time audio/subtitle delay sync, chapter navigation, and automatic per-video resume so that every file plays accurately without leaving UFM.
- As a viewer encountering a device or stream quirk, I want to switch seamlessly between the **MPV Pro Engine** and the **Standard Engine** from Player Settings or directly inside the video player without losing my current playback position.
- As a mobile viewer, I want pinch-to-zoom and pan, aspect ratio/crop modes, touch screen lock, orientation lock/toggle, hold-to-2x speed boost, frame-by-frame stepping, A-B looping, and video frame screenshot capture so that I have full tactile control over playback.
- As an enthusiast viewer, I want real-time picture adjustments (brightness, contrast, saturation, gamma, hue), native HDR-to-SDR tone-mapping, debanding, custom GLSL shader support (such as Anime4K), audio volume boost above 100%, and a multi-band audio equalizer so that I can tune video and audio to desktop-player standards.
- As a regular viewer, I want to customize and rearrange on-screen player controls, set a sleep timer, and browse a dedicated playback history with resume positions so that the player adapts to my habits.
- As an Android TV user, I want to operate all applicable playback, engine switching, subtitle/audio sync, chapter, aspect, tuning, shader, sleep timer, and history features comfortably with a D-pad remote, with clear yellow focus highlights, visible active selection states, and crisp readable unfocused controls.

## Functional Requirements

### 1. Dual-Engine Selection & Compatibility
- **FR-01 (Selectable Video Engine):** Provide a user-configurable Video Playback Engine setting with two modes — **MPV Pro Engine** (`libmpv` + `libass`) and **Standard Engine** (existing player) — configurable in Player Settings and switchable on the fly from the in-player quick menu, resuming at the current timestamp when switched.
- **FR-02 (Existing Paths Preserved):** Audio-only playback, background audio notification/MediaSession controls, Mini-Player, SVG animations, and Twin Window inline video playback MUST continue working without regression on the Standard Engine.
- **FR-03 (Universal Media Sources):** The MPV Pro Engine MUST play local storage files, SAF document URIs, and UFM's network/cloud streams (SMB, SFTP, FTP, WebDAV, DLNA, and RClone cloud providers via UFM's existing streaming bridge) seamlessly.

### 2. Format, Decoding & Subtitle Power
- **FR-04 (Hardware & Software Decoding Modes):** Provide user-selectable video decoding modes (`Auto`, `HW`, `HW+`, `SW`) in Player Settings and the in-player quick menu, with seamless reload at the current position when changed and automatic fallback if a chosen hardware mode cannot decode a stream.
- **FR-05 (Full ASS/SSA Styled Subtitles & Dual Subtitles):**
  - On the MPV Pro Engine, render full `libass` ASS/SSA styled subtitles (embedded fonts, positioning, animations, karaoke, overlapping dialogue) as well as SRT, VTT, PGS/bitmap, and external subtitle files loaded from local or network storage.
  - Support **Dual Subtitles** (selecting a primary and secondary subtitle track simultaneously, positioned cleanly without overlap).
  - Retain UFM's existing subtitle styling customization for unstyled/override subtitle tracks.
- **FR-06 (Audio & Subtitle Delay Sync):** Provide real-time audio delay and subtitle delay offset controls (positive and negative millisecond steps, e.g., ±50 ms increments plus quick reset to 0 ms) directly from the player overlay, with live visual feedback of the active offset.
- **FR-07 (Chapter Navigation):** Detect embedded chapters in supported containers (MKV, MP4, etc.), render chapter markers on the seek bar, provide a chapter list picker to jump directly to any chapter, and support previous/next chapter stepping.
- **FR-08 (Automatic Per-Video Resume):** Automatically save the playback position for each video (local and network/cloud) when paused, exited, or switched, and automatically resume on next open (configurable in Player Settings: Always Resume, Ask, or Start from Beginning). Mark videos as completed when playback reaches near the end (e.g., ≥95%) so re-opening starts from the beginning.

### 3. Power-User Playback Controls
- **FR-09 (Pinch-to-Zoom & Pan):** Support two-finger pinch-to-zoom (100% up to 400%) and single-finger drag panning while zoomed on Mobile, displaying a live zoom percentage indicator and a quick one-tap reset to 100%.
- **FR-10 (Aspect Ratio & Crop Modes):** Provide quick cycling and selection of video scaling/aspect modes: Fit, Fill/Crop, Stretch, Original (1:1), 16:9, 4:3, and 21:9, with a brief on-screen indicator of the active mode.
- **FR-11 (Screen Lock & Orientation Lock):**
  - Provide a **Screen Lock** toggle on Mobile that disables accidental touch gestures, seek bar taps, and playback buttons until explicitly unlocked via an unobtrusive unlock affordance.
  - Provide an **Orientation Lock / Rotate** control on Mobile allowing manual switching between Portrait, Landscape, Reverse Landscape, and Auto-Rotate independently of system auto-rotate.
- **FR-12 (Hold-for-2x Speed & Granular Speed Control):**
  - Support press-and-hold on the video surface (Mobile) to temporarily boost playback speed (default 2.0x, configurable preset) while held, returning smoothly to the previous speed on release, with an on-screen speed indicator pill.
  - Provide granular playback speed selection (0.25x to 4.0x in fine increments plus quick presets) accessible on both Mobile and Android TV without conflicting with the hold-for-2x gesture.
- **FR-13 (Frame-by-Frame Stepping):** Provide step-forward and step-backward single-frame controls (automatically pausing playback if triggered while playing), displaying current timestamp/frame feedback.
- **FR-14 (A-B Loop):** Provide an A-B loop control allowing the user to mark point A, mark point B, continuously loop between A and B, visually highlight the A-B range on the seek bar, and clear the loop in one action.
- **FR-15 (Video Frame Screenshot Capture):** Provide a one-tap / D-pad screenshot capture action with a configurable option to capture clean video-only or video-with-subtitles, saving to the user's Pictures / UFM Screenshots directory with confirmation feedback.

### 4. Video & Audio Tuning
- **FR-16 (Picture / Color Adjustments):** Provide real-time video picture controls for Brightness, Contrast, Saturation, Gamma, and Hue, with per-parameter sliders, numeric values, and a one-tap Reset to Defaults option.
- **FR-17 (HDR Tone-Mapping, Debanding & Video Quality Options):** Provide in-player controls (on the MPV Pro Engine) for HDR-to-SDR tone-mapping algorithm selection (e.g., Auto, Clip, Reinhard, Hable, BT.2390), Debanding toggle/strength, and video scaling/interpolation presets, with clear indication when an option applies only to the MPV Pro Engine.
- **FR-18 (Custom GLSL Shaders):** Allow users on the MPV Pro Engine to import, enable/disable, reorder, and delete custom `.glsl` post-processing shaders (such as Anime4K upscaling/restoration shaders), with a one-tap "Disable All Shaders" safety toggle and performance notice.
- **FR-19 (Audio Volume Boost >100%):** Provide an optional software volume boost extending gain above 100% (up to 200%) with clear visual distinction on the volume indicator when boost is active and a safety toggle in Player Settings.
- **FR-20 (Multi-Band Audio Equalizer):** Provide an in-player audio equalizer with toggleable enable/disable, built-in presets (Flat, Bass Boost, Vocal/Dialogue, Cinema, Night/Late Listening, Custom), and adjustable frequency band sliders persisted across sessions.

### 5. Player UX, Customization & Convenience
- **FR-21 (Customizable & Rearrangeable Player Controls):** Allow users to show/hide and reorder quick-action buttons on the player overlay (separately configurable for Mobile Portrait, Mobile Landscape, and Android TV), with a "Reset to Default Layout" option.
- **FR-22 (Sleep Timer):** Provide an in-player sleep timer with quick presets (15m, 30m, 45m, 60m, End of Current Video/Track, Custom duration), a subtle countdown badge on the overlay, and cancel/extend actions. When expired, playback pauses gracefully and releases keep-screen-on.
- **FR-23 (Dedicated Playback History):** Maintain a persistent local playback history list of recently played videos (title, source/path, last position, duration, timestamp, thumbnail where available), with a Playback History screen/sheet to resume, remove individual entries, or clear all, plus a privacy toggle to pause/disable history recording.
- **FR-24 (Settings Backup & Restore):** All new player preferences (selected engine, decoder mode, resume behavior, hold-speed preset, volume boost limit, EQ preset/bands, picture/HDR/deband defaults, button layout customization, history toggle, and custom shader configurations) MUST be included in UFM's Settings Backup & Restore export/import.

### 6. Android TV & Accessibility Compliance
- **FR-25 (Android TV D-Pad Ergonomics):** Every applicable feature (engine switch, decoder mode, audio/sub delay, external/dual subtitles, chapters, aspect/crop, speed, frame step, A-B loop, screenshot, picture/HDR/deband/shader tuning, volume boost, audio EQ, button customization, sleep timer, and playback history) MUST be fully operable using only a D-pad remote (Up/Down/Left/Right/Center/Back/Menu) with predictable focus traversal and no focus traps. Mobile-only touch gestures (pinch-to-zoom, touch screen lock, orientation lock) are gracefully omitted on TV.
- **FR-26 (Android TV Focus, Selection & Unfocused Readability Standard):**
  - **Focused State:** Every focusable control, button, slider row, preset chip, chapter row, history row, and settings item on Android TV MUST display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** Every selectable, checkable, or active toggle/chip/option (e.g., active engine, active decoder mode, active aspect mode, active speed preset, active EQ preset, active shader toggle, active A-B loop state, active sleep timer) MUST visibly highlight its active state even when unfocused using an accent-tinted surface + 2dp bright accent border with crisp white text (respecting Colorblind Palette).
  - **Unfocused State:** Every unfocused TV button and interactive control MUST remain clearly readable with a visible frosted glass surface/outline and crisp bright white text and icons — never dark/grey low-contrast text on a dark translucent surface.
- **FR-27 (Localization, Policy Sync & Open-Source Attribution):** All new user-facing strings MUST use translatable string resources (no hardcoded English text). Open-source license notices for `libmpv`, `libass`, and `FFmpeg` (and any new dependencies) MUST be added to the in-app Open Source Licenses / Policy screens and published Terms & Privacy Policy pages, updating the policy "Last Updated" month from **November 2026** to **December 2026**.

## Non-Functional Requirements
- **NFR-01 (Google Play, Amazon & FOSS Compliance):**
  - All bundled native binaries (`libmpv`, `libass`, and dependencies) MUST be built without `--enable-nonfree` components and remain 100% compatible with UFM's GPLv3 license and Google Play / Amazon / F-Droid policies.
  - Every native `.so` library MUST satisfy Android 15+ / Google Play **16 KB memory page size alignment** (`0x4000`).
- **NFR-02 (Shared FFmpeg & Lean Binary Footprint):** `libmpv` MUST link against UFM's existing bundled FFmpeg shared libraries rather than duplicating FFmpeg binaries, keeping incremental native size minimal (~5–8 MB per ABI) and avoiding duplicate-symbol or packaging conflicts.
- **NFR-03 (Playback Performance & Thermal Efficiency):** 1080p and 4K hardware-decoded playback on both engines must remain smooth without frame drops, audio stutter, or excessive thermal throttling on mid-range Mobile and Android TV devices. When shaders, debanding, picture adjustments, and EQ are disabled/default, playback must run on the lowest-overhead path.
- **NFR-04 (Privacy):** Zero ads, analytics, or telemetry. Playback history, resume positions, and imported shaders are stored strictly locally on-device.
- **NFR-05 (Lifecycle & State Resilience):** Screen rotation, PiP transitions, background/foreground switches, engine switching, decoder mode switching, and network stream rebuffering must preserve active playback state cleanly without crashes, native memory leaks, or UI desynchronization.

## Edge Cases & Error States
- **Engine Initialization or GPU Driver Failure:** If the MPV Pro Engine fails to initialize or encounters an unsupported GPU/surface error on an older or quirky Android TV box, automatically fall back to the Standard Engine (or offer an immediate one-tap fallback) with a clear explanatory message.
- **Invalid or Heavy Custom GLSL Shader:** If a user imports a malformed `.glsl` file or a shader that fails to compile or causes severe lag, catch the error gracefully without crashing playback, auto-disable the failing shader, and show a clear error toast.
- **Missing or Unavailable Media in History:** If a Playback History entry points to a deleted local file or offline network share, show an actionable error message and offer to remove the stale entry.
- **Network / Cloud Stream Seeking & Frame Stepping:** On non-seekable live streams or high-latency remote streams, guard frame-stepping, A-B loop, and resume saving gracefully with clear user feedback.
- **A-B Loop Boundary Conditions:** Setting B before A swaps A/B cleanly or prompts the user; switching videos automatically clears any active A-B loop.
- **Audio/Subtitle Delay Extremes:** Clamp delay offsets to sensible bounds (e.g., ±10 seconds) and reset per-file by default so a delay set for one out-of-sync video does not silently affect the next video.
- **Hold-for-2x vs. Screen Lock:** When Screen Lock is active on Mobile, hold-for-2x, pinch-to-zoom, and all swipe/tap gestures are suppressed until unlocked.
- **PiP & Background Transitions:** Entering PiP or audio-only background mode dismisses open tuning/chapter/shader/history sheets cleanly, preserves active audio EQ/volume boost and sleep timer, and restores full controls on return.
- **Customizable Controls Lockout Prevention:** Prevent hiding essential menu/exit/unlock controls so users can never lock themselves out of player settings or exiting playback.

## Out of Scope
- Replacing the Standard Engine for audio-only playback, Mini-Player, SVG animations, or Twin Window inline video playback.
- Built-in third-party media server libraries (e.g., dedicated Jellyfin/Plex catalog browsers) beyond UFM's existing network/cloud/DLNA browsing.
- Dedicated standalone music library or 360° voice-reactive audio visualizers.
- Rewriting the player UI in a different UI framework.

## Success Criteria
- [ ] **Dual-Engine & Fallback:** Users can select between **MPV Pro Engine** and **Standard Engine** in Player Settings and switch mid-playback at the same timestamp; audio-only, Mini-Player, SVG, and Twin Window inline playback work with zero regression.
- [ ] **Format, Decoding & Subtitles:** MPV Pro Engine plays local, SAF, and network/cloud videos with HW/HW+/SW decoding, full `libass` ASS/SSA styled subtitles, dual subtitles, external subtitles, real-time audio/sub delay sync, embedded chapters, and per-video auto-resume.
- [ ] **Power-User Controls:** Pinch-to-zoom & pan, aspect/crop modes, screen lock, orientation lock, hold-for-2x speed, granular speed picker, frame-by-frame stepping, A-B loop, and video screenshot capture all work smoothly on Mobile (and all applicable controls work via D-pad on Android TV).
- [ ] **Video & Audio Tuning:** Picture adjustments, HDR tone-mapping, debanding, custom `.glsl` shader import/toggle (e.g., Anime4K), volume boost `>100%`, and multi-band audio EQ work in real time and reset cleanly.
- [ ] **Customization, Sleep Timer & History:** Users can customize/rearrange player buttons (Portrait, Landscape, TV), set/cancel a sleep timer (including "End of Video"), and view/resume/clear Playback History.
- [ ] **Settings Backup, Localization & Policy Sync:** All new preferences round-trip cleanly through Settings Backup & Restore, all UI strings are externalized for translation, `libmpv`/`libass`/`FFmpeg` license attributions appear in the app and published policy pages, and the policy "Last Updated" date is updated from November 2026 to December 2026.
- [ ] **Google Play & Binary Compliance:** All bundled `.so` libraries pass 16 KB page-size alignment verification (`0x4000`), share UFM's existing FFmpeg without duplication, contain zero nonfree components, and build cleanly across Google Play, Amazon, and FOSS flavours.
- [ ] **Android TV UI Standard:** On Android TV, every new player control, sheet, dialog, chip, slider row, and settings item passes visual verification for Focused (yellow highlight + dark text/icons, Colorblind Palette compliant), Selected/Checked unfocused (accent tint + 2dp border + white text), and Unfocused (frosted glass + bright white text/icons) states with full D-pad navigability.
