# Specification: Reliable Local & Network Video Playback, One-Time MPV Capability Lock & Cascade-Skip Prevention

## Overview
When playing videos over local storage (internal, SD/USB, SAF) or network storage (LAN, SMB, FTP, SFTP, WebDAV, or Cloud shares), playback currently starts on Standard Engine while preloading MPV Pro in the background, which causes mid-playback stalls/pauses, premature skips, and—especially over network shares—rapid cycling through every remaining video in the playlist in seconds without playing any of them. This specification defines the requirements to:
1. Replace the dual-stream background-upgrade flow with a **one-time permanent device capability check** — locking unsupported devices permanently to **Standard Engine**, and making **MPV Pro** the direct default engine on supported devices (no Standard-first start and no parallel background-preload stream) for **both local and network videos**, without ever skipping or pausing the currently playing video during changeover.
2. Ensure local, SAF, and network videos play reliably from start to finish without premature end-of-file auto-advance, remote server connection exhaustion, malformed stream paths, or unbounded error-skip cascades.

## Platform & Flavour Scope
- **Platforms:** Both (Android Mobile & Android TV / Fire TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Media Sources:** All video sources — Local storage (internal, SD card, USB OTG), SAF / `content://` URIs, Vault/encrypted playback, and all Network/Cloud protocols (LAN/HTTP, SMB, FTP, FTPS, SFTP, WebDAV, Cloud).
- **Browser Modes (if applicable):** N/A — applies to the built-in Media Player (launched from Standalone, Tabbed, or Twin Window browsers), Media Player Settings, and the Twin Window Video Player.

## User Stories
- As a user on a device that does **not** support MPV, I want UFM to detect this once and permanently use Standard Engine — never probing for MPV again and never offering an MPV toggle that will fail.
- As a user on a device that **does** support MPV, I want MPV Pro to be the default video engine and start videos directly without wasting a second simultaneous network connection on background preloading, while still letting me switch to Standard Engine if I choose.
- As a user watching videos stored locally (internal storage, SD/USB, SAF) or on a LAN, SMB, FTP, SFTP, WebDAV, or Cloud share, I want each video to play smoothly from start to finish without prematurely skipping to the next file or pausing unexpectedly.
- As a user streaming from a home NAS, Windows share, or FTP server with strict concurrent-connection limits, I want UFM to stay well within server connection limits so opening a video or navigating a playlist never fails due to self-inflicted connection exhaustion.
- As a user with Auto-play next enabled, I want the player to advance to the next video **only** when the active video genuinely reaches its natural end — never when a track is stopped, switched, or encounters a mid-playback stream error.
- As a user with Auto-Skip on Error enabled, I want the player to stop after 3 consecutive track failures and present a clear error dialog (Retry / Skip / Close) rather than racing through an entire folder of videos when a network share becomes unreachable.
- As an Android TV user navigating Media Player Settings, the in-player engine switcher, or a playback error dialog with a D-pad remote, I want every button and option to remain clearly readable and visually distinct across Focused, Selected, and Unfocused states.

## Functional Requirements

### One-Time MPV Device Capability Check & Engine Selection
- **FR-01 — Single Permanent Device Capability Check (Zero Extra Streams):** UFM MUST perform at most **one** persisted check per device to determine whether MPV Pro is supported on that device:
  - When this one-time check has not yet been completed, playback begins on **Standard Engine** and the one-time MPV capability check evaluates device support for that same video **without opening any new or duplicate network stream**.
  - Once the result (supported or unsupported) is determined and persisted, UFM MUST reuse that persisted result permanently and MUST NEVER re-probe MPV availability on subsequent videos or errors.
- **FR-02 — Permanent Standard Engine Lock on Unsupported Devices:** If the one-time check determines the device does **not** support MPV:
  - Video playback MUST always remain on **Standard Engine** (the currently playing video continues uninterrupted with no pause or skip).
  - MPV Pro options MUST be unavailable (hidden or permanently disabled) in Media Player Settings and in the in-player engine switcher so the user can never enable or re-enable MPV on that device.
  - The player MUST NEVER attempt to initialize, preload, switch to, or fall back to MPV Pro again.
- **FR-03 — Direct MPV Pro Default on Supported Devices:** If the one-time check determines the device **does** support MPV:
  - **MPV Pro** MUST become the default video engine (unless the user explicitly selects **Standard Engine**).
  - On all subsequent videos, playback MUST start **directly** on the active selected engine (MPV Pro by default, or Standard if user-selected) with **no** Standard-first startup and **no** parallel background-preload stream.
  - The legacy **Auto (background upgrade)** mode MUST be removed so the user-facing engine choice on supported devices is simply **MPV Pro (Default)** or **Standard**. Existing installations previously set to **Auto** MUST cleanly resolve to **MPV Pro** on supported devices and **Standard** on unsupported devices.
  - **Standard Engine** remains available on supported devices both as a manual setting/in-player switch and as a single-track fallback if a specific video fails to decode on MPV Pro.
- **FR-03a — Seamless Engine Changeover Without Extra Streams, Skipping, or Pausing:** During the one-time capability check outcome (whether MPV is determined to be supported or unsupported) and during any engine changeover or per-track fallback (MPV Pro ↔ Standard), the player MUST NOT open competing duplicate network streams and MUST continue playing the **current video** seamlessly from its current playback position — it MUST NEVER skip to the next video and MUST NEVER leave the currently playing video paused or stalled.

### Reliable Local & Network Playback & End-of-Playback Accuracy
- **FR-04 — True End-of-Playback Detection Only:** Across **both local/SAF and network/cloud videos**, end-of-playback auto-advance (Auto-play next and Repeat modes) MUST trigger **only** when the currently active video engine finishes playing the current video at its genuine end-of-file. Stopped, cancelled, replaced, or errored playback events MUST NEVER be treated as natural video completion.
- **FR-05 — Inactive Engine Isolation:** Across **both local/SAF and network/cloud videos**, events emitted by an inactive or tearing-down video engine MUST NEVER advance the playlist, stop the active engine, or disrupt ongoing playback.
- **FR-06 — No Auto-Advance on Mid-Playback Errors or Stream Drops:** If a **local/SAF or network** video disconnects, stalls, or encounters a read/decode error mid-playback (after playing for any duration, such as a few seconds), the player MUST NOT advance to the next video as if playback ended. Instead, the player MUST either fall back cleanly to the alternate video engine (if supported and not yet tried for the current track, continuing from the current position without pausing) or pause/stop and present an actionable error state with **Retry**.
- **FR-07 — Accurate Remote Path & File Size Resolution Across All Network Protocols:** Every network protocol supported by UFM (SMB in both share mode and server/root mode, FTP, FTPS, SFTP, WebDAV, HTTP/LAN, and Cloud shares) MUST resolve a valid, non-empty remote file path and accurate stream metadata for both Standard and MPV Pro playback engines, as well as for companion subtitle scanning.
- **FR-08 — Remote Server Connection Discipline:** Playing a network video and switching tracks MUST NOT flood the remote server with redundant simultaneous connections:
  - Opening or playing a video MUST use a single active streaming connection per track (never opening competing simultaneous streams for the same video).
  - Switching tracks, switching engines, or closing the player MUST promptly release remote file handles and network connections before opening new ones.
  - Auxiliary background tasks (such as metadata/artwork extraction and companion subtitle scanning) MUST NOT exhaust server connection pools or fail with threading errors, and their failure MUST remain silent and non-disruptive to playback.
- **FR-09 — Bounded Consecutive-Failure Circuit Breaker (Max 3):** Across **both local/SAF and network/cloud playlists**, when **Auto-Skip on Error** is enabled and multiple consecutive tracks fail to open or play, the player MUST stop auto-skipping after **3 consecutive failures** and display the playback error dialog with **Retry**, **Skip**, and **Close** actions. Playing any track successfully (actual playback progress) MUST reset the consecutive-failure counter to `0`.
- **FR-10 — Preserve Existing Playback Continuity:** Fixing engine selection and local/network playback stability MUST preserve all existing valid playback behaviors:
  - Genuine end-of-video **Auto-play next**, **Repeat Off / One / All**, **Shuffle**, **Up Next** countdown, and **Sleep Timer** end-of-media handling.
  - Immediate playback on manual **Next**, **Previous**, **Queue Drawer**, and **TV Playlist** track selection.
- **FR-11 — Twin Window Video Player Parity:** Both **local/SAF and network** video playback in the **Twin Window Video Player** MUST obey the same one-time MPV capability lock, seamless changeover (no skipping or pausing), end-of-file accuracy, connection discipline, mid-playback error handling, and consecutive-error protection as the full-screen Media Player.
- **FR-12 — Android TV Focus, Selected, and Unfocused Readability Compliance:** On Android TV, the playback error dialog (**Retry**, **Skip**, **Close** buttons), Media Player Settings Video Engine row, and in-player engine switcher MUST strictly adhere to UFM's Android TV visual standard:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** Any selectable or active option MUST visibly highlight its active selection even when unfocused (accent-tinted surface with a bright 2dp accent border and crisp white text, respecting Colorblind Palette).
  - **Unfocused State:** Every unfocused button and interactive control MUST remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons — never dark or low-contrast grey text on a transparent dark background.

## Non-Functional Requirements
- **NFR-01 — Connection Efficiency:** Streaming a video over SMB or FTP MUST stay comfortably below typical home-server limits (e.g., Windows SMB concurrent session limits and FTP servers restricting clients to 2–4 simultaneous connections per IP).
- **NFR-02 — Fast Recovery & Clean Teardown:** Releasing handles on track skip, engine switch, or player exit MUST complete promptly without hanging the UI thread or leaking open sockets/file descriptors.
- **NFR-03 — No UI Thread Blocking:** The one-time MPV capability check, network path resolution, handle cleanup, metadata lookups, and subtitle scans MUST execute without blocking the UI thread, causing ANRs, or throwing wrong-thread player access exceptions.
- **NFR-04 — Cross-Flavour Parity:** Identical capability-lock, playback reliability, and error handling behavior across Google Play, Amazon, and FOSS (F-Droid) builds.

## Edge Cases & Error States
- **Engine Changeover While Playing:** Whether the one-time capability check resolves to MPV supported or unsupported, or a per-track fallback / manual engine switch occurs mid-video, playback resumes on the **same video** at the **same position** in the **playing** state — never skipping to the next item and never stalling in a paused state.
- **Unsupported Device After Upgrade or Restore:** If settings are restored from a backup (e.g., from an MPV-capable device onto an unsupported device) with MPV Pro selected, the unsupported device MUST still enforce the permanent Standard Engine lock and never attempt to run MPV.
- **SMB Server-Mode vs. Share-Mode Paths:** Videos inside subfolders of an SMB server root (where the share name is the first path segment) and videos inside a directly mounted SMB share MUST both resolve valid share and file paths without producing empty paths or "Network Name Not Found" errors.
- **Strict FTP Connection Limits (e.g., 1–2 connections per IP):** Playing a video over FTP and rapidly skipping through a playlist MUST not trigger "Too many connections" rejections or leave stale open sessions behind.
- **Mid-Playback Wi-Fi Glitch or Server Restart:** If the network drops 5 seconds into a 30-minute video, playback MUST NOT skip through the remaining 20 videos in the folder; it must either fall back cleanly or stop and show an error dialog with **Retry**.
- **Rapid Manual Track Skipping (Next / Previous):** Pressing Next/Previous rapidly across a network playlist MUST cancel in-flight loads cleanly, ignore any resulting stop events from superseded tracks, and play only the final selected track.
- **Single-Video Network Queue:** If a single network video fails to play, the player MUST immediately display the error dialog (Retry / Close) without attempting to skip.
- **Mixed Corrupted + Valid Files in a Network Folder:** If 1 or 2 files in a folder are genuinely corrupted and **Auto-Skip on Error** is enabled, the player skips them and plays the next valid video (resetting the consecutive-failure count). If 3 consecutive files fail, auto-skipping halts and displays the error dialog.
- **Mixed Local and Network / Audio and Video Queues:** Transitioning between local and network media, or between video and audio tracks, MUST cleanly release any prior network streaming session and never trigger false end-of-playback events.
- **Very Short Valid Videos (e.g., 2–5 second clips):** Genuine short videos that truly play to completion MUST still trigger normal Auto-play next / Repeat behavior when they reach their actual end.

## Out of Scope
- Redesigning the Media Player UI, seek bar, or Settings screen layout beyond updating the Video Engine option behavior.
- Adding new network protocols or changing how network shares are configured/saved.
- Modifying offline/local-only audio playback behavior beyond preserving existing continuity.
- Changing how remote servers themselves enforce connection limits.

## Success Criteria
- [ ] On a device that does **not** support MPV, the one-time capability check runs once while the first video plays on **Standard Engine** without opening any new stream, permanently locks playback to **Standard Engine**, removes/disables MPV options in Settings and the in-player switcher so MPV cannot be re-enabled, and never probes or attempts MPV again.
- [ ] On a device that **does** support MPV, the one-time capability check runs once without opening a duplicate network stream, persists **MPV Pro** as the default engine, and starts all subsequent videos directly on **MPV Pro** without a Standard-first startup or parallel background-preload stream; **Standard Engine** remains selectable manually and available as a single-track fallback.
- [ ] During the one-time capability check (whether supported or unsupported) and any engine changeover or per-track fallback on **both local/SAF and network** videos, no competing duplicate network stream is opened, and the currently playing video NEVER skips to the next track and NEVER gets left paused or stalled.
- [ ] Playing videos over local storage, SAF, SMB (both share mode and server/root mode), FTP, SFTP, WebDAV, and LAN/Cloud plays smoothly past the initial seconds to true completion without prematurely jumping to the next video.
- [ ] Stopping a track, switching engines, or encountering a mid-playback read/decode error or network drop NEVER triggers false end-of-playback auto-advance on local or network videos.
- [ ] Streaming and skipping through a network video playlist does not exhaust SMB or FTP server connection limits, and produces no empty-path proxy errors or wrong-thread metadata access errors in device logs.
- [ ] With **Auto-Skip on Error** enabled, when local or network files fail repeatedly, the player stops after **3 consecutive failures** and displays the error dialog with **Retry**, **Skip**, and **Close** instead of cycling through the entire playlist.
- [ ] Genuine short and long local and network videos still auto-advance normally when **Auto-play next** is enabled and respect **Repeat Off / One / All**, **Shuffle**, and **Sleep Timer**.
- [ ] Both the full-screen Media Player and Twin Window Video Player exhibit this behavior on Mobile and Android TV across Google Play, Amazon, and FOSS flavours.
- [ ] On Android TV, the playback error dialog buttons (**Retry**, **Skip**, **Close**), Media Player Settings Video Engine row, and in-player engine switcher pass Focused (yellow highlight + dark text/icons, Colorblind Palette aware), Selected (accent surface + 2dp border + white text where applicable), and Unfocused (frosted glass border + crisp white text/icons) readability checks.
