# Specification: FTPS / FTPES Support & FTP Listing Compatibility

## Overview
Add support for encrypted FTP connections — both **Explicit FTP over TLS (FTPES)** and **Implicit FTP over TLS (FTPS)** — alongside existing plain FTP, including safe handling of self-signed certificates (commonly used by FileZilla Server and Windows IIS), actionable error guidance when a server requires TLS, and reliable directory listing on servers such as FileZilla Server in mixed explicit-TLS/plain-FTP mode. All browser modes and media streaming/playback must work over encrypted FTP connections on both Mobile and Android TV.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes:** All (Standalone, Tabbed, Twin Window)

## User Stories
- As a user connecting to a FileZilla Server or Windows IIS server that enforces TLS, I want to choose **Explicit FTP over TLS (FTPES)** or **Implicit FTP over TLS (FTPS)** when creating or editing an FTP connection so that I can browse and manage files securely.
- As a user with a home or LAN FTP server using a self-signed certificate, I want to inspect a warning and choose to trust and remember the certificate fingerprint (or optionally allow self-signed certificates for that connection) so that I can connect without weakening security for other connections.
- As a user who accidentally tries to connect with plain FTP to a server that requires TLS, I want a clear, actionable error message (explaining that the server requires SSL/TLS and pointing me to switch the encryption mode to FTPES/FTPS) instead of only a raw error code.
- As a user connecting to FileZilla Server configured for "Explicit FTP over TLS and insecure plain FTP", I want folders containing files to display their actual contents instead of falsely reporting "This folder is empty".
- As a user with audio or video files on an FTPS/FTPES server, I want to stream and play them (including large AV files) across Mobile and Android TV without connection drops or playback failures.
- As an Android TV user configuring an FTP/FTPES/FTPS connection with a D-pad, I want every encryption selector, toggle, dialog button, and certificate prompt control to clearly show focused, selected/checked, and unfocused states so that I can always see what is selected and where focus is.

## Functional Requirements

### Encryption Mode Selection
- **FR-01:** Users can select the FTP encryption mode when adding or editing an FTP connection:
  - **Plain FTP** (unencrypted, default port `21`)
  - **Explicit FTP over TLS (FTPES)** (upgrades connection via TLS on default port `21`)
  - **Implicit FTP over TLS (FTPS)** (TLS from initial connect on default port `990`)
- **FR-02:** Changing the encryption mode updates the default port only if the user has not entered a custom port.
- **FR-03:** Existing saved FTP connections continue to work as Plain FTP with no data loss or forced reconfiguration.
- **FR-04:** The encryption mode is clearly indicated when viewing or editing a saved FTP connection.

### Certificate Trust & Self-Signed Certificates (TOFU + Optional Toggle)
- **FR-05:** By default, server TLS certificates are validated against the system trust store.
- **FR-06:** When a server presents an untrusted or self-signed certificate during Test Connection or connection establishment, the user is prompted with a clear warning showing key certificate details (at minimum: host/subject, issuer, validity period, and SHA-256 fingerprint) and options to **Trust & Remember**, **Cancel**, or reject.
- **FR-07:** If the user trusts a certificate, its fingerprint is remembered for that specific connection profile. On subsequent connections, if the server presents the same fingerprint, the connection proceeds without re-prompting.
- **FR-08:** If a previously trusted certificate's fingerprint changes on a later connection, the user is warned clearly that the server certificate has changed and must explicitly re-trust or cancel before proceeding.
- **FR-09:** Each FTP connection profile also provides an optional per-connection toggle (off by default) to allow self-signed/untrusted certificates without blocking connection, accompanied by a brief security notice.
- **FR-10:** Users can revoke/reset a remembered certificate fingerprint when editing a connection profile.

### Actionable TLS & Error Messaging
- **FR-11:** When a Plain FTP connection attempt receives a server error indicating TLS/SSL is required (such as `534 Policy requires SSL` or equivalent), the Test Connection and browse error message must clearly state that the server requires encrypted FTP (FTPES/FTPS) and guide the user to change the encryption mode in connection settings.
- **FR-12:** TLS handshake failures, certificate rejections, and expired/mismatched certificate errors display understandable, non-cryptic messages explaining the reason and next step.
- **FR-13:** Connection failures never expose passwords or sensitive credentials in error messages or logs.

### Directory Listing Compatibility (FileZilla Server & Mixed Mode)
- **FR-14:** Connecting to FileZilla Server configured with "Explicit FTP over TLS and insecure plain FTP" (as well as "Require explicit FTP over TLS") must accurately list all files and subfolders in shared directories (including folders containing only files and no subfolders, such as folder `A`).
- **FR-15:** Passive data connections over both plain FTP and TLS-protected data channels (PROT P) succeed reliably across FileZilla Server and Windows IIS, avoiding false "This folder is empty" results.
- **FR-16:** When a directory listing command fails due to a protocol/permission/data-channel error, the UI displays an error state rather than silently showing "This folder is empty".

### Browsing, Transfers, Container Modes & Media Playback
- **FR-17:** All existing FTP operations (browse, download, upload, rename, delete, create folder, copy/move, Test Connection) work identically over Plain FTP, FTPES, and FTPS.
- **FR-18:** FTPS/FTPES connections work across all browser container modes: Standalone, Tabbed, and Twin Window (including cross-pane operations).
- **FR-19:** Media files (audio and video, including large AV files) on FTPS/FTPES servers can be streamed and played smoothly using the app's media playback capabilities.

### Android TV UI & D-Pad Focus Compliance
- **FR-20:** All Android TV screens, dialogs, encryption mode selectors, toggles, and certificate trust prompts adhere to the three-state readability standard:
  - **Focused State:** Every focusable item displays the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** Every selectable, checkable, or toggleable control (such as encryption mode selectors and option chips) visibly highlights its active selection even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette).
  - **Unfocused State:** Every unfocused button and interactive control remains clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons — never static dark/black or low-contrast grey text on a near-transparent dark background.

## Non-Functional Requirements
- **NFR-01 (Security):** Use modern TLS protocols (TLS 1.2+ preferred/required where supported by the server); encrypt both the control channel and data channel (PROT P) when FTPES/FTPS is enabled; never disable certificate validation globally across other connections.
- **NFR-02 (Backwards Compatibility):** Existing saved Plain FTP profiles, backups, and exports continue to load and behave properly without breaking older profiles.
- **NFR-03 (Performance & Reliability):** Large directory listings and large AV file transfers/streams over FTPS/FTPES must remain responsive without freezing the UI.
- **NFR-04 (Localization):** All new user-facing labels, encryption mode names, certificate warning dialogs, and error messages use translatable string resources (no hardcoded English strings in code).
- **NFR-05 (Accessibility & TV Usability):** Complete keyboard/D-pad navigability across all new dialogs and controls on Android TV, respecting the active Colorblind Palette.
- **NFR-06 (Store Compliance):** No proprietary/non-FOSS dependencies that break the F-Droid / FOSS build flavour.

## Edge Cases & Error States
- Server advertises TLS on port 21 (FTPES) and user leaves encryption on Plain FTP → returns `534 Policy requires SSL` → clear actionable message directing user to switch to FTPES.
- Server runs Implicit FTPS on port 990 and user mistakenly selects Plain FTP or FTPES → clear timeout/handshake guidance suggesting Implicit FTPS.
- Server uses a self-signed certificate (FileZilla Server / Windows IIS) → certificate prompt shows host, issuer, validity, and SHA-256 fingerprint; user can Trust & Remember or Cancel.
- Previously trusted self-signed certificate is regenerated or replaced (changed fingerprint) → warning displayed before reconnecting; user must explicitly re-trust or cancel.
- Server runs FileZilla Server in "Explicit FTP over TLS and insecure plain FTP" mode and client connects to a folder with files and no subfolders → files are listed accurately, never falsely reported as empty.
- Data channel listing fails (e.g., blocked passive port, TLS session reuse rejection, or firewall drop) → explicit error shown instead of "This folder is empty".
- User cancels the certificate trust prompt during Test Connection or browsing → connection aborts cleanly without saving an untrusted fingerprint.
- User switches encryption mode on an existing connection that has a custom port (e.g., `2121`) → custom port is preserved.
- User switches from Plain FTP to FTPES/FTPS on an existing saved connection → connection updates cleanly and prompts for certificate trust if needed on next connect.
- Connection profile is restored from backup → encryption mode and optional self-signed setting are preserved safely.
- Playing/streaming a large video or audio file over FTPS/FTPES when seeking or pausing → stream resumes or reconnects gracefully without crashing.

## Out of Scope
- Investigating or optimizing external `.flac` audio track loading latency over SMB in MPV Pro Engine (mentioned as a separate side note in the email thread).
- Changes to SFTP protocol behavior (confirmed working by the user).
- Client certificate (mutual TLS / mTLS) authentication.
- Automatic server-side configuration guides for Windows Firewall or FileZilla Server setup.
- Active-mode FTP configuration beyond existing defaults.

## Success Criteria
- [ ] Users can create, edit, test, and connect to FTP profiles using **Plain FTP**, **Explicit FTP over TLS (FTPES)**, and **Implicit FTP over TLS (FTPS)**.
- [ ] Connecting to FileZilla Server with **"Require explicit FTP over TLS"** succeeds and lists files accurately.
- [ ] Connecting to FileZilla Server with **"Explicit FTP over TLS and insecure plain FTP"** lists all files in folders (including folders with only files and no subfolders) instead of showing "This folder is empty".
- [ ] Connecting to Windows IIS FTPES with a self-signed certificate works via the **Trust & Remember** fingerprint prompt (and via the optional per-connection allow-self-signed toggle).
- [ ] A changed fingerprint on a previously trusted certificate triggers a clear warning requiring explicit re-trust or cancel.
- [ ] Trying Plain FTP against a server returning `534 Policy requires SSL` displays a clear, helpful message advising the user to switch to FTPES/FTPS.
- [ ] Failed directory listings display an explicit error rather than falsely showing "This folder is empty".
- [ ] Browsing, file operations, and streaming/playback of large AV files work over FTPS/FTPES in **Standalone**, **Tabbed**, and **Twin Window** modes.
- [ ] Feature builds and works across **Mobile** and **Android TV** and across **Google**, **Amazon**, and **FOSS** store flavours.
- [ ] On Android TV, all new controls, selectors, toggles, and certificate prompt buttons pass the 3-state readability check: **Focused** (yellow highlight + dark text/icons, respecting Colorblind Palette), **Selected/Checked (Unfocused)** (accent-tinted surface + 2dp accent border + white text), and **Unfocused** (frosted glass surface/outline + crisp white text/icons).
- [ ] Existing saved Plain FTP connections remain intact and functional after upgrading.
