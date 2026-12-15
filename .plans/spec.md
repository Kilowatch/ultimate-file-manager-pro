# Specification: Phone-to-TV Connection Status Synchronization & File Transfer Integrity

## Overview
When a user connects their mobile phone to their Android TV via UFM's Phone-to-TV Device Pairing feature, the phone reports a connected state and can browse TV storage, but the Android TV still displays the phone's action button as **Connect** instead of **Connected**, and copying files over the link produces corrupted files. This specification defines the requirements to restore accurate bidirectional connection status reporting and byte-for-byte reliable file transfers (copy, move, streaming/opening, and standard file operations) across Mobile and Android TV while preserving existing pairing security protections.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile & Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** Standalone, Tabbed, Twin Window

## User Stories
- As a mobile user connecting to my Android TV, I want both my phone and my TV to accurately display **Connected** once the session is active so that I can trust the connection state on both devices.
- As a user transferring files between my phone and Android TV (Phone → TV and TV → Phone), I want copied and moved files to arrive intact and byte-for-byte identical to the source so that media, documents, and archives are never corrupted.
- As a user browsing my TV's storage from my phone (or vice versa), I want opening, streaming, copying, moving, renaming, and deleting files to work reliably without silent corruption or unexpected permission/security rejections on an authenticated paired session.
- As an Android TV user navigating the Device Pairing screen with a D-pad remote, I want the paired device's **Connect / Connected** button to remain clearly readable and visually distinct across Focused, Selected/Connected, and Unfocused states.

## Functional Requirements
- **FR-01 — Bidirectional Connection Status Synchronization:** When a paired phone successfully connects to an Android TV (and when a TV connects to a phone), both devices MUST reflect the active connected state. On Android TV, the paired phone entry MUST keep the existing **Disconnect** button + green icon when connected (and **Connect** + red icon when disconnected), display a clear **"Connected"** / **"Disconnected"** status text next to the IP, and remain live in the background even when UFM's UI is closed until manually disconnected on either side. The TV MUST NOT falsely flip a paired phone to disconnected by probing a server port on the phone.
- **FR-02 — Accurate State After Reconnection & Resume:** If the user leaves and returns to the Device Pairing screen on either Mobile or Android TV, or if a previously paired device automatically reconnects after standby/network recovery, both devices MUST display the true current connection state (**Connected** when an active verified session exists; **Connect** when disconnected).
- **FR-03 — Byte-for-Byte File Copy Integrity (Both Directions):** Copying single files, multiple files, and nested folders from **Phone → TV** and from **TV → Phone** MUST produce destination files whose byte length and content are 100% identical to the source files (verified by cryptographic checksum / exact byte comparison) across small files (bytes/KB), medium files (MB), and large files (hundreds of MB / GB).
- **FR-04 — Move Operation Integrity:** Moving files or folders in either direction (**Phone → TV** or **TV → Phone**) MUST complete the transfer and verify destination integrity before removing the source file. If a transfer fails, is interrupted, or fails integrity verification, the source file MUST NOT be deleted.
- **FR-05 — Streaming, Opening, and Standard Remote File Operations:** Opening/streaming media or documents, renaming, creating folders, and deleting files over an active paired Phone-to-TV connection MUST work reliably across Standalone, Tabbed, and Twin Window browser modes without corrupting file payloads or failing spuriously on valid paired requests.
- **FR-06 — Direct Streaming & Clean Failure Handling (Zero Temp Files on TV):** Because Android TV devices have limited storage, transfers to/from Android TV MUST NOT create temporary/duplicate staging files (such as `.ufm_tmp`) on TV storage. Transfers MUST stream directly to the destination with exact byte-length verification; if a file transfer fails or is truncated mid-way (due to network drop, timeout, authentication failure, or insufficient storage), the user MUST be shown a clear, actionable error state, and the incomplete destination file MUST be deleted so no silent 0-byte or half-written corrupted file is left behind.
- **FR-07 — Preserve Pairing Security Controls:** Restoring connection status synchronization and file transfer reliability MUST NOT weaken or remove authentication, pairing verification, or unauthorized-access protections. Unpaired or unauthenticated devices on the local network MUST remain blocked from browsing, connecting, or transferring files; only validly paired and authenticated sessions may access storage and transfer files.
- **FR-08 — Consistent Behavior Across Browser Containers:** Browsing, copying, moving, and opening files over the Phone-to-TV connection MUST work identically across Standalone Browser, Tabbed Browser, and Twin Window (including pane-to-pane transfers between Local/SAF storage and the paired TV share).
- **FR-09 — Android TV Focus, Selected, and Unfocused Readability Compliance:** On the Android TV Device Pairing screen, the paired device card and its **Connect / Connected** button (and all sibling controls) MUST strictly adhere to UFM's Android TV visual standard:
  - **Focused State:** Standard yellow focus highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Connected State (Unfocused):** Visibly highlighted active state (accent-tinted surface with a bright 2dp accent border and crisp bright white text/icons, respecting Colorblind Palette) so the user can immediately distinguish a connected device from a disconnected one even when D-pad focus is elsewhere.
  - **Unfocused State:** Visible frosted glass surface/outline with crisp bright white text and icons — never static dark/grey or unreadable text on transparent dark glass.

## Non-Functional Requirements
- **NFR-01 — Data Integrity:** Zero silent data corruption across all supported file types (binary executables/APKs, video/audio media, images, compressed archives, documents, and empty 0-byte files).
- **NFR-02 — Security Preservation:** All paired-device requests must remain authenticated and authorized; no plaintext credential exposure, no authentication bypass, and no path-traversal regressions.
- **NFR-03 — Responsiveness & Latency:** Connection status updates on the Android TV UI must reflect a newly established or terminated phone connection promptly (within a few seconds) without blocking the UI thread.
- **NFR-04 — Reliability Under Large Transfers:** Large file copies and multi-file batch transfers must stream cleanly without out-of-memory crashes, premature security/session timeouts, or silent truncation.
- **NFR-05 — Cross-Flavour Parity:** Behavior must be consistent across Google Play, Amazon, and FOSS (F-Droid) builds with zero proprietary-service dependencies.

## Edge Cases & Error States
- **Phone connects while TV is already on the Device Pairing screen:** The TV immediately updates the phone's button from **Connect** to **Connected** without needing to restart or re-enter the screen.
- **Phone connects while TV is on another screen (or in background), then user opens Device Pairing on TV:** The TV immediately shows the phone's button as **Connected**.
- **Phone disconnects, app closes, or Wi-Fi drops:** Both phone and TV revert to the disconnected (**Connect**) state cleanly without hanging in a stale **Connected** state.
- **Files with special characters or Unicode in names:** Copying/moving files with spaces, parentheses, non-ASCII characters, or multiple dots transfers without name mangling or corruption.
- **0-byte empty files and very large files (>1 GB):** Both transfer cleanly with exact byte size match (0 bytes remains 0 bytes; large files do not truncate or overflow size limits).
- **Duplicate filename at destination:** Follows UFM's existing conflict handling cleanly without corrupting either the existing or incoming file.
- **Insufficient storage on destination (TV or Phone):** Transfer fails gracefully with a clear error message, leaves no corrupted partial file at the destination, and preserves the source file (especially on Move).
- **Mid-transfer network interruption:** Transfer reports failure clearly instead of silently completing with a truncated/corrupted file.
- **Unpaired or revoked device attempts to connect or transfer:** Request is rejected cleanly; TV does not show the device as connected and no file access is granted.
- **Security rules / session token expiry during a long transfer:** Active transfers by an authenticated paired device do not fail mid-stream due to overly tight per-request or idle timeouts, while genuinely expired/revoked sessions are cleanly rejected with a clear reconnect path.

## Out of Scope
- Redesigning the overall Device Pairing onboarding flow, QR code / PIN pairing UX, or Main Menu tile layout.
- Adding new transfer protocols (e.g., Bluetooth, Wi-Fi Direct, or cloud relay) beyond the existing local-network Phone-to-TV pairing connection.
- Modifying unrelated network protocols (SMB, FTP, SFTP, WebDAV, Cloud/RClone) unless directly shared with the broken Phone-to-TV transfer path.
- Changing Windows/Linux desktop companion apps unless they share the exact same broken server-side transfer behavior.

## Success Criteria
- [ ] Connecting from a paired phone to an Android TV updates **both** the phone and the Android TV Device Pairing screen to show connected state (**Disconnect** button + green icon + **"Connected"** status label next to IP), persisting even after closing UFM on TV until manually disconnected.
- [ ] Disconnecting from either side updates **both** devices back to the disconnected (**Connect**) state.
- [ ] Copying files of varying sizes (0-byte, small text/image, medium archive, large video) from **Phone → TV** produces destination files that match the source SHA-256 checksum 100% of the time.
- [ ] Copying files of varying sizes from **TV → Phone** produces destination files that match the source SHA-256 checksum 100% of the time.
- [ ] Moving files in both directions preserves 100% data integrity and never deletes the source file if a transfer fails or is interrupted.
- [ ] Opening/streaming, renaming, and deleting files over the paired Phone-to-TV connection work reliably across Standalone, Tabbed, and Twin Window modes.
- [ ] Interrupted or failed transfers surface a clear error and do not leave silent corrupted/truncated files behind.
- [ ] Unpaired/unauthenticated devices remain blocked from connecting, browsing, or transferring files.
- [ ] Android TV Device Pairing **Connect / Connected** button and sibling controls pass Focused (yellow highlight + dark text/icons, Colorblind Palette aware), Selected/Connected (accent surface + 2dp border + white text), and Unfocused (frosted glass border + crisp white text/icons) readability checks.
- [ ] All fixes apply consistently across Google Play, Amazon, and FOSS store flavours.
