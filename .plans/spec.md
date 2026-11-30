# Specification: Android 17 Local Network Access, Windows 11 NFS Compatibility & First-Run Setup Wizard Improvements

## Overview
This specification addresses three user-reported issues and improvements: (1) ensuring Android 17 Local Network Access permission is proactively requested with a clear rationale across all local-network entry points—including adding and scanning for shares—rather than failing silently; (2) restoring reliable Windows 11 NFS server discovery, connection, and browsing compatibility to at least v2.1.4-FOSS behavior; and (3) improving the First-Run Setup Wizard by enabling "Show hidden files" by default for new installs and adding an Appearance configuration step.

## User Stories
- As an Android 17 user with no network shares configured yet, I want to be prompted to grant Local Network Access when I open Network Shares or scan for SMB/NFS/DLNA hosts so that discovery works instead of silently reporting no servers found.
- As an Android 17 user using any local-network feature (Network Shares, Add Share, SMB/NFS/DLNA scanning, Web Share, Device Pairing, or ADB/LAN tools), I want a clear explanation before the system permission prompt and an easy path to System Settings if I previously denied it.
- As an Android 17 user who declined Local Network Access, I want to see a clear "permission required" state with a button to grant access or open Settings, rather than misleading "No hosts/servers found" messages.
- As a user connecting to a Windows 11 NFS server (such as Windows Services for NFS, WinNFSd, or haneWIN NFS Server), I want server discovery, mounting, and browsing to work reliably as in v2.1.4-FOSS, including automatic NFSv3/NFSv4 fallback.
- As a new user going through the First-Run Setup Wizard, I want "Show hidden files" enabled by default (for visibility and security awareness) while still being able to toggle it off if I prefer.
- As a new user setting up the app for the first time, I want an Appearance step in the First-Run Setup Wizard to choose my preferred theme (System, Light, or Dark) and layout/view mode right away.
- As an existing user upgrading the app, I want my current "Show hidden files" and appearance preferences to remain untouched.

## Functional Requirements

### 1. Android 17 Local Network Access Permission & Discovery Flow
- **FR-01 (Universal Entry-Point Coverage):** On Android 17 and higher, every local-network entry point must check for Local Network Access permission before performing LAN operations. Covered entry points include:
  - Opening the Network Shares screen (auto-shows the rationale dialog immediately on screen open if permission is not yet granted)
  - Opening the Add Share screen and tapping Scan for SMB hosts, Scan for NFS servers, Scan for DLNA servers, or browsing remote exports/shares
  - Testing or saving a non-loopback local network share
  - Opening/browsing any local network share (Standalone, Tabbed, and Twin Window modes)
  - Starting or using Web Share, Device Pairing, and any other LAN discovery or local-network server/client feature
- **FR-02 (Pre-Prompt Rationale Dialog):** Whenever Local Network Access is not yet granted and has not been permanently denied, the app must present a clear, contextual rationale dialog explaining why local network access is needed before triggering the Android system permission prompt.
- **FR-03 (Permanent Denial & Settings Recovery):** When Local Network Access has been permanently denied (or manually turned off in system settings under Nearby Devices / Local Network), the rationale dialog and in-screen prompts must clearly guide the user and provide a direct action button to open the app's system Settings page.
- **FR-04 (No Misleading Empty Scan Results):** Host and server discovery dialogs (SMB, NFS, DLNA, and other LAN scanners) must never display "No hosts found" or "No servers found" when Local Network Access permission is missing. Instead, they must display a clear permission-required state with an action to grant permission or open Settings.
- **FR-05 (Permission-Required Banner / State):** If the user declines the permission prompt on screens such as Network Shares or Add Share, the screen must remain usable while displaying a clear permission-required banner or state with a button to retry granting permission or open Settings.
- **FR-06 (Automatic Resume After Grant):** When the user returns to the app after granting Local Network Access in System Settings (or via the system dialog), the permission-required banner/state must automatically clear and the pending or requested action (such as scanning or connecting) must be able to proceed immediately without restarting the app.
- **FR-07 (Loopback Exemption):** Connections targeting loopback/localhost addresses must not be blocked by or prompt for Local Network Access permission.
- **FR-08 (Pre-Android 17 Compatibility):** On devices running Android 16 and earlier, Local Network Access permission prompts and banners must never appear, and existing behavior must remain unchanged.

### 2. Windows 11 NFS Server Compatibility
- **FR-09 (Windows 11 NFS Discovery):** Local network NFS server discovery must reliably detect Windows 11 NFS servers (including Windows Services for NFS, WinNFSd, and haneWIN NFS Server) and list their available exports when Local Network Access is granted.
- **FR-10 (Reliable Connection & Mounting):** Connecting to and mounting Windows 11 NFS exports must succeed reliably without spurious timeouts or protocol failures, matching or exceeding v2.1.4-FOSS compatibility.
- **FR-11 (Protocol Auto-Detection & Fallback):** When NFS Version is set to "Auto", the app must automatically detect the server's supported protocol version and gracefully fall back between NFSv4 and NFSv3 when a Windows 11 NFS server only supports one version or rejects the initial version handshake. Explicit NFSv3 and NFSv4 selections must continue to be respected.
- **FR-12 (Windows Export Path & Permission Handling):** The app must correctly handle Windows-style NFS export paths (e.g., drive-letter exports, leading/trailing slashes, spaces, and case sensitivity) and Windows NFS permission/authentication modes during mount, directory listing, and file operations.
- **FR-13 (Actionable NFS Error Reporting):** If connecting to or browsing an NFS server fails for reasons other than missing Local Network Access permission (such as unreachable host, invalid export path, or permission denied by server), the app must display a clear, specific error message distinguishing the failure from a missing Android permission.

### 3. First-Run Setup Wizard Enhancements
- **FR-14 (Default "Show Hidden Files" for New Installs):** On a fresh installation (new users), "Show hidden files" must default to **enabled** in the First-Run Setup Wizard, with a brief explanation of its benefit (including security/visibility awareness) and a toggle allowing the user to disable it if desired.
- **FR-15 (Preserve Existing User Preferences):** Upgrading users who have already completed setup or previously configured "Show hidden files" must keep their existing setting unchanged.
- **FR-16 (Appearance Step in Setup Wizard):** Add a dedicated Appearance step as **Step 1** of the First-Run Setup Wizard on **Mobile** (skipped on Android TV, which uses a fixed dark TV theme; View Density/Layout remains its own dedicated step on both Mobile and TV) allowing new users to configure:
  - **Theme mode:** System default, Light, Dark, or AMOLED Black
  - **Material You (Dynamic Color):** Toggle on Android 12+ mobile devices
- **FR-17 (Immediate Application & Persistence):** Selections made in the Appearance step and Hidden Files toggle must apply immediately, persist to the app's standard user settings, and remain compatible with Settings Backup & Restore.

## Non-Functional Requirements
- **NFR-01 (Mobile & Android TV Parity):** All new/updated dialogs, permission-required states, and applicable First-Run Setup Wizard steps must support both Mobile (touch) and Android TV (D-pad focus navigation and readable TV typography/layout). The Appearance wizard step is Mobile-only (skipped on Android TV).
- **NFR-02 (UFMStandard Compliance):** **All dialogs** touched or added by this feature—including the Local Network rationale dialog, SMB/NFS/DLNA host and server scan dialogs, permission-required dialogs/states, and NFS error dialogs—as well as banners, option cards, and wizard steps must strictly adhere to `UFMStandard` (frosted glass container, transparent dialog window background, embedded primary-over-secondary action buttons with no legacy AlertDialog positive/negative buttons, `UFMStandard` Mobile & TV button styles, and modern glass option cards).
- **NFR-03 (Localization):** All new or modified user-facing text must be localizable, with no hardcoded English strings, and updated strings must not leave stale translations behind.
- **NFR-04 (Performance & Responsiveness):** Permission checks must be instantaneous without blocking the UI thread; NFS discovery and connection fallback must complete within reasonable timeouts without freezing the interface.
- **NFR-05 (Security & Privacy):** Local Network Access permission must only be requested contextually when the user interacts with local-network features (never unsolicited on unrelated screens). Enabling "Show hidden files" by default improves user awareness of hidden files without weakening vault or system security protections.

## Edge Cases & Error States
- **Permission revoked mid-session:** If the user revokes Local Network Access in Android Settings while the app is in the background and returns to Network Shares, Add Share, or an active network browser, the app detects the revoked state and displays the permission-required prompt/banner rather than crashing or showing empty results.
- **User dismisses/cancels rationale dialog:** Dismissing the dialog via Back button or tapping outside returns the user safely to the screen with the permission-required state visible, allowing them to re-trigger the prompt later.
- **Permission denied once vs. permanently denied:** First denial allows re-prompting via the system dialog; subsequent permanent denial switches the primary action to open Android App Settings directly.
- **Device offline / Wi-Fi disabled vs. permission denied:** If Local Network Access is granted but the device has no LAN/Wi-Fi connectivity, show a network connectivity message rather than a permission error.
- **Windows 11 NFS server with non-standard port or multiple exports:** Discovery and manual entry must support custom ports and servers exposing multiple exports, including exports containing spaces or drive-letter paths.
- **Windows 11 NFSv3-only server when set to Auto:** Auto mode attempts connection and cleanly falls back to NFSv3 without failing the entire mount or requiring the user to manually switch settings.
- **First-Run Setup Wizard skipped or navigated backward:** Navigating back and forth between wizard steps preserves chosen Theme, Layout/View, and Hidden Files selections; skipping the wizard applies sensible defaults (including "Show hidden files" enabled for fresh installs).
- **Android TV Appearance step:** Selecting Light/Dark/System theme and layout options via D-pad must remain clearly visible and focusable on TV displays.

## Out of Scope
- Changing cloud storage (RClone) authentication or cloud provider browsing flows (cloud storage uses internet access, not Local Network Protection).
- Redesigning the main Settings screen outside of reflecting preferences selected in the First-Run Setup Wizard.
- Adding new network protocols beyond existing SMB, FTP, SFTP, SCP, NFS, and DLNA support.
- Migrating or overwriting "Show hidden files" or theme/layout preferences for existing users who have already configured the app.
- Rewriting SMB or FTP client protocols (only Android 17 Local Network permission gating applies to SMB/DLNA/other LAN features).

## Success Criteria
- [ ] On an Android 17 device with Local Network Access not yet granted, opening Network Shares or tapping Scan in Add Share (SMB, NFS, or DLNA) immediately presents the rationale dialog followed by the system permission prompt.
- [ ] On an Android 17 device with Local Network Access denied, scanning for SMB, NFS, or DLNA hosts never displays "No hosts/servers found"; instead, it displays a clear permission-required state with a working button to grant permission or open System Settings.
- [ ] Granting Local Network Access via the prompt or System Settings and returning to the app clears the permission-required state and allows LAN discovery and share connections to succeed immediately.
- [ ] All local-network entry points (Network Shares, Add Share, Network Browser in Standalone/Tabbed/Twin Window, Web Share, Device Pairing, and LAN tools) enforce the same Android 17 permission flow consistently on Mobile and Android TV.
- [ ] Windows 11 NFS servers (Services for NFS, WinNFSd, haneWIN) are discovered, mounted (including in Auto mode with NFSv3/NFSv4 fallback), and browsed reliably on par with or better than v2.1.4-FOSS.
- [ ] Fresh installations show "Show hidden files" enabled by default in the First-Run Setup Wizard, while existing installations preserve their prior preference.
- [ ] The First-Run Setup Wizard includes a working Mobile-only Appearance step as Step 1 (System / Light / Dark / AMOLED Black + Material You toggle on Android 12+), skipped on Android TV, with selections applying immediately and persisting across restarts.
- [ ] All dialogs created or modified (Local Network rationale, SMB/NFS/DLNA scan dialogs, and NFS error dialogs) strictly follow `UFMStandard` on both Mobile and Android TV.
