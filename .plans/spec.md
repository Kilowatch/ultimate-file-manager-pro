# Specification: User-Reported Fixes & Player Enhancements (v2.3.1 Feedback)

## Overview
Address five user-reported issues from `error.txt`: consistent Local Network Access permission enforcement and onboarding across all local-network features, reliable "Save to…" incoming file export handling (all file types, metadata display, and duplicate auto-renaming), external subtitle and external audio track loading in the Internal Player (mpv Pro), landscape 3-button navigation overlap on the Internal Player menu button, and independent pane navigation in Twin Window mode.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** Standalone, Tabbed, and Twin Window

## User Stories
- **Local Network Access:** As a user on Android versions that gate local network access, I want UFM to prompt me during initial permission onboarding and before any local-network action (including adding WebDAV or pairing Elevated Access / Wireless ADB) so that connections do not fail silently or show confusing timeouts.
- **"Save to…" Incoming Export:** As a user sharing or exporting files from third-party apps into UFM, I want all file formats (including `.txt`, `.csv`, `.md`, `.json`), filenames with special characters, source/file metadata, and repeated exports of the same filename to save reliably without silently failing.
- **Internal Player External Tracks:** As a user watching videos in the Internal Player (mpv Pro), I want to load external subtitle files (from local storage or network servers) and external audio files as selectable audio streams so I can watch videos with custom subtitles or dubbed/commentary audio.
- **Internal Player Landscape Navigation:** As a Mobile user with standard 3-button software navigation (Home, Back, Recents) in landscape mode, I want to tap the Internal Player's top-right menu button without accidentally triggering the system Back button and exiting playback.
- **Twin Window Navigation:** As a user in Twin Window mode with a pending Copy or Move operation, I want each pane's back/up navigation to operate strictly on that pane (and allow navigating up to storage/network roots such as mounted SMB servers) without hijacking the other pane or prematurely closing Twin Window.

## Functional Requirements

### 1. Local Network Access Permission & Onboarding
- **FR-01:** On Android versions where Local Network Access is a runtime/special permission, include Local Network Access in the initial "Grant Permissions" onboarding screen alongside Notifications, Storage Access, App Access, and Install Apps.
- **FR-02:** On Android versions where Local Network Access permission does not exist, hide or omit the Local Network Access onboarding item so users are not shown an inapplicable permission.
- **FR-03:** Before initiating any local-network operation—including adding or connecting to SMB, NFS, FTP, SFTP, WebDAV, Elevated Access (Wireless ADB pairing/connection), LAN scanner, or local server tools—check whether Local Network Access is granted (on supported Android versions).
- **FR-04:** If Local Network Access is not granted, block the raw connection attempt and present the "Allow Local Network Access" dialog explaining why the permission is needed, with actions to grant/continue or dismiss ("Not now"), rather than letting the operation fail with a generic timeout or hang in an empty device-selection state.
- **FR-05:** If the user dismisses the permission dialog ("Not now"), show a clear, actionable message indicating that Local Network Access is required for the requested local-network feature.

### 2. "Save to…" Incoming File / Export Handling
- **FR-06:** Support saving incoming shared/exported files of any text, data, or binary format (including `.txt`, `.csv`, `.md`, `.json`, and arbitrary MIME types or extensionless streams) to the user-selected destination folder.
- **FR-07:** Correctly sanitize and preserve valid filenames containing Unicode characters, dashes, spaces, or multiple dots (e.g., `Package info –– com.magic.apps.pack.view.txt`) when resolving display metadata and writing to storage.
- **FR-08:** Display accurate file metadata in the "Save to UFM" panel for all incoming files—including file name, file size (when provided or determinable from the stream), and source app name when available—without showing an empty/blank info state for `.txt` or special-character filenames.
- **FR-09:** When a file with the same name already exists in the destination folder during "Save to…", automatically rename the incoming file with an incrementing counter suffix before the extension (e.g., `apps-2026-12-07 (1).json`, `apps-2026-12-07 (2).json`) and complete the save.

### 3. Internal Player (mpv Pro) — External Subtitles & External Audio Tracks
- **FR-10:** In the Internal Player video screen (when using mpv Pro engines), provide options in the player track/menu controls to load an external subtitle file and to load an external audio file.
- **FR-11:** Allow users to browse and pick external subtitle files (common subtitle formats such as `.srt`, `.ass`, `.ssa`, `.vtt`, `.sub`, etc.) from both local storage and configured network sources/servers.
- **FR-12:** Allow users to browse and pick external audio files (common audio formats such as `.mp3`, `.aac`, `.m4a`, `.flac`, `.ogg`, `.opus`, `.ac3`, `.dts`, `.wav`, etc.) from both local storage and configured network sources/servers.
- **FR-13:** Once loaded, register the external subtitle or external audio file as an active/selectable track in the current playback session so the user can switch between embedded and external tracks seamlessly.
- **FR-14:** On Android TV, all new track-picker dialogs, menus, and buttons MUST follow the Android TV Focus & Button Readability Standard:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
  - **Selected / Checked State (Unfocused):** Active/selected track or option visibly highlighted (`state_checked="true"` / `state_selected="true"` using an accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette) even when unfocused.
  - **Unfocused State (Buttons & Controls):** Frosted glass surface/outline with bright primary (white) text and icons—never dark/low-contrast grey text on a near-transparent dark background.

### 4. Internal Player — Landscape Menu Button & System Bar Insets
- **FR-15:** In landscape orientation on Mobile devices with 3-button software navigation (or any system navigation bar / display cutout), position the Internal Player top-right menu button (3 vertical dots) and top overlay controls safely inside system bar and cutout insets so tapping the menu button never overlaps with the system Back/Home/Recents bar or triggers a system Back action.
- **FR-16:** Ensure touch targets for the top-right menu button remain comfortably tappable in both landscape orientations (left and right rotation) and in portrait orientation.

### 5. Twin Window — Independent Pane Navigation
- **FR-17:** In Twin Window mode, tapping the top-left Back/Up navigation arrow in a pane MUST navigate only that specific pane and MUST NOT modify the directory or state of the opposite pane.
- **FR-18:** Navigating back/up to the root of a storage location within a Twin Window pane MUST allow the user to reach the storage/network selection view (including mounted SMB/network servers) within that pane rather than closing Twin Window.
- **FR-19:** Closing Twin Window MUST only occur via an explicit close/exit Twin Window action (or when the user explicitly confirms exiting Twin Window), not as an unintended side effect of tapping a pane's back/up arrow while trying to switch storage sources.
- **FR-20:** Pending Copy/Move selection state and "Paste Here (N)" action bar MUST remain intact across both panes while the user navigates either pane between local folders and mounted network servers (e.g., SMB).

## Non-Functional Requirements
- **NFR-01 (Reliability):** "Save to…" must flush and close streams safely, never leaving 0-byte or partial files behind on error, and report a clear error message if writing fails.
- **NFR-02 (Compatibility):** Local Network Access checks must gracefully no-op on Android versions prior to the introduction of the Local Network Access permission.
- **NFR-03 (Accessibility & TV Compliance):** All new or updated dialogs, onboarding items, and player controls must support TalkBack content descriptions, RTL layouts, Colorblind Palettes, and Android TV D-pad focus/unfocused readability standards.
- **NFR-04 (Network Streaming):** Loading external subtitle or audio files from network sources in mpv Pro must not block the UI thread and must show a clear error if the remote file is unreachable.

## Edge Cases & Error States
- **Local Network Access revoked mid-session:** If the user revokes Local Network Access in system settings while UFM is running and then attempts a local-network action (e.g., adding WebDAV or Wireless ADB pairing), UFM detects the missing permission and shows the "Allow Local Network Access" dialog.
- **"Save to…" missing stream metadata:** If the sending app provides a `content://` URI with no `DISPLAY_NAME` or `SIZE` column, UFM falls back to a sensible default filename (derived from MIME type or timestamp) and displays "Unknown size" rather than hiding the file info panel or aborting the save.
- **"Save to…" multiple duplicates:** Saving the same filename 3+ times sequentially produces `name (1).ext`, `name (2).ext`, `name (3).ext` without overwriting existing files.
- **External track load failure:** If a selected external subtitle or audio file is corrupted, unsupported, or on an unreachable network share, mpv Pro continues playing the main video and displays a non-fatal error notification.
- **Twin Window at storage root:** When a pane is already at the storage/network root picker, tapping Back in that pane does not affect the other pane.

## Out of Scope
- Adding new cloud storage providers or modifying RClone backends.
- Redesigning the entire "Save to…" UI beyond fixing metadata display, file type handling, and duplicate auto-renaming.
- Changing how Android's system Wireless Debugging pairing works internally beyond ensuring Local Network Access permission is checked and prompted beforehand.
- Adding subtitle/audio support to non-mpv legacy player engines if they do not natively support external streams.

## Success Criteria
- [ ] Local Network Access appears in the "Grant Permissions" onboarding screen on supported Android versions and is checked before adding WebDAV, initiating Wireless ADB Elevated Access, or using any other local-network feature.
- [ ] Attempting WebDAV setup or Wireless ADB pairing without Local Network Access shows the "Allow Local Network Access" dialog instead of timing out or hanging on an empty device list.
- [ ] "Save to…" successfully saves `.txt`, `.csv`, `.md`, and `.json` exports (including filenames with special characters like `––`), displays file name/size/source info in the panel, and auto-renames duplicate files as `name (1).ext`.
- [ ] Internal Player (mpv Pro) allows loading external subtitle and external audio files from both local storage and network sources, and they appear as selectable tracks during playback.
- [ ] On Mobile in landscape mode with 3-button software navigation active, tapping the Internal Player's top-right 3-dot menu button opens the player menu cleanly without triggering system Back.
- [ ] In Twin Window mode with a pending Copy/Move selection, tapping the top-left Back/Up arrow in the lower (or upper) pane navigates only that pane, allows switching to a mounted SMB/network server, and preserves "Paste Here (N)" without syncing the other pane or closing Twin Window.
- [ ] All Android TV UI additions/updates pass Focused (yellow highlight, dark text/icons), Selected/Checked (unfocused accent surface + 2dp accent border, white text), and Unfocused (frosted glass + bright white text/icons) readability checks.
