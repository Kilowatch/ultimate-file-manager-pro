# Specification: UFM Media Player Standard-First Startup & Seamless MPV Upgrade

## Overview
Currently, the UFM Media Player attempts to start video playback using the MPV engine by default. On devices that do not support MPV (such as certain Android TV devices), playback stalls for 6–7 seconds before falling back to the Standard engine. This change reverses the startup flow so video playback always begins immediately on the Standard engine on both Mobile and Android TV, and then seamlessly upgrades/fails over to MPV only if the device supports it.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to UFM Media Player regardless of how media is launched)

## User Stories
- As a user on Android TV or Mobile, I want video playback to start immediately on the Standard engine so that I never experience a 6–7 second startup delay or black screen waiting for MPV initialization.
- As a user on an MPV-capable device, I want the player to seamlessly upgrade from Standard to MPV once MPV support is confirmed, preserving my playback position, speed, and state without jarring interruption.
- As a user on a device that does not support MPV, I want the player to remember that MPV is unsupported so future video playbacks stay on Standard cleanly without retrying MPV every time.
- As a power user, I want Standard to be the default engine while still retaining the ability to explicitly choose Standard or MPV in Settings or the Player Quick Menu.

## Functional Requirements
- **FR-01 (Standard-First Startup):** Video playback in the UFM Media Player MUST always start immediately on the Standard engine rather than starting on MPV.
- **FR-02 (Default Engine Preference):** **Auto (Standard → MPV)** MUST be the default video engine preference for the player (applying to all users, including existing installs, so playback always starts on Standard and upgrades to MPV when supported). Users may also explicitly select **Standard** (Standard-only, never upgrades) or **MPV Pro** (explicit retry/upgrade, still starting Standard-first).
- **FR-03 (Seamless Upgrade / Failover to MPV):** When MPV is not disabled on the device (and the user has not restricted playback to Standard-only), the player checks MPV support without blocking initial Standard playback and seamlessly switches to MPV once MPV is confirmed ready and supported on the device.
- **FR-04 (Seamless State Preservation on Switch):** When switching from Standard to MPV (or falling back from MPV to Standard), the player MUST preserve the current playback position, play/pause state, and playback speed so the transition feels seamless to the user.
- **FR-05 (Device Capability Persistence):** If MPV initialization or playback fails because the device does not support MPV, the player MUST remain on (or cleanly return to) Standard and remember that MPV is unsupported on that device so subsequent video playbacks do not retry MPV automatically.
- **FR-06 (Manual Override / Retry):** When MPV is auto-disabled on an unsupported device, the MPV chip in the Player Quick Menu MUST be disabled/greyed out. If the user explicitly selects **MPV Pro** in Player Settings, the unsupported-device flag MUST be cleared so MPV is retried on the device (still starting Standard-first). If the user explicitly selects **Standard**, the player MUST stay on Standard and not auto-upgrade to MPV.
- **FR-07 (Scope of Media):** This startup and failover behavior applies to video playback across local, network, cloud, and SAF sources. Audio-only playback is unaffected.
- **FR-08 (Android TV UI Compliance):** Any Android TV Settings or Quick Menu controls related to engine selection or status MUST comply with the Android TV Focus & Button Readability Standard (standard yellow focus highlight with high-contrast dark text/icons when focused; visible accent-tinted surface and border for selected/checked states when unfocused; visible frosted glass surface/outline and bright white text/icons for unfocused controls, respecting the active Colorblind Palette).

## Non-Functional Requirements
- **NFR-01 (Startup Latency):** Initial video frame rendering on Standard MUST begin immediately without waiting for MPV native availability checks or initialization timeouts.
- **NFR-02 (Reliability):** An MPV failure on an unsupported device MUST never crash the player, leave a blank/frozen video surface, or interrupt ongoing Standard playback longer than necessary to recover.
- **NFR-03 (Consistency):** Behavior MUST be consistent across Mobile and Android TV, and across all store flavours (Google, Amazon, FOSS).

## Edge Cases & Error States
- **Unsupported Device (e.g., Android TV without MPV support):** Standard starts playing immediately; MPV check determines MPV is unsupported (or fails safely in the background), marks the device as unsupported, and Standard continues uninterrupted.
- **MPV Fails After Initial Readiness:** If MPV passes the initial check but fails during playback/decoding on a specific file or device, the player falls back to Standard at the current playback position and marks MPV unsupported if the failure indicates device incompatibility.
- **User Seeks or Pauses Before Upgrade Completes:** If the user pauses, seeks, or changes speed on Standard before the upgrade to MPV completes, MPV MUST adopt the latest user state (position, play/pause, speed) upon switching.
- **Rapid Track Switching / Next-Previous / Activity Exit:** If the user switches tracks or closes the player before the MPV upgrade completes, any pending MPV initialization or switch for the previous track MUST be cancelled cleanly.
- **Existing Users With Saved Default Preference:** Existing installations that previously defaulted to MPV without an explicit user choice should transition cleanly to the new Standard-first startup behavior.

## Out of Scope
- Audio-only playback engine selection or behavior.
- Adding new MPV video filters, shaders, or decoding features unrelated to startup and failover.
- Removing the user's ability to manually switch engines in Settings or the Player Quick Menu.

## Success Criteria
- [ ] Opening any video on Mobile or Android TV begins playback immediately on the Standard engine with no 6–7 second MPV startup delay.
- [ ] On an MPV-capable device, playback starts on Standard and seamlessly upgrades to MPV while preserving playback position, play/pause state, and speed.
- [ ] On a device that does not support MPV (such as the user's Android TV), playback starts on Standard, detects lack of MPV support without stalling, persists that MPV is unsupported, and does not retry MPV on subsequent playbacks.
- [ ] Manually selecting MPV in Settings or the Player Quick Menu clears the unsupported-device memory and attempts MPV again; manually selecting Standard prevents automatic upgrade to MPV.
- [ ] Switching tracks or closing the player mid-transition leaves no lingering audio, surface glitches, or crashes.
- [ ] Any Android TV UI touched for engine selection or status meets Focused, Selected/Checked, and Unfocused readability standards.
