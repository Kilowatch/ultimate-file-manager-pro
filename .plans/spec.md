# Specification: Reliable Protected Directory Listing Under Elevated Access

## Overview
When browsing protected storage directories (`Android/data` and `Android/obb`) using elevated access (such as UFM Internal / built-in Local Wireless ADB, Shizuku, Porter, or Shevery), users can encounter incomplete listings where only a folder or two appear, or folders that appear empty even though they contain data or failed to load. This specification defines the required behavior so elevated access consistently exposes all accessible app folders and their contents across internal and removable storage, and clearly distinguishes genuinely empty folders from listing errors or OS/ROM restrictions instead of silently showing an empty folder.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV.
- **Store Flavours:** All store flavours — Google Play, Amazon, and FOSS (F-Droid).
- **Browser Modes (if applicable):** All three — Standalone, Tabbed, and Twin Window browsers.

## User Stories
- As a **power user with elevated access**, I want `Android/data` and `Android/obb` (on both internal storage and SD/USB drives) to show all accessible app folders and their contents rather than only a partial subset or falsely empty folders.
- As a **user using UFM Internal, Shizuku, Porter, or Shevery**, I want consistent protected-folder browsing behavior regardless of which elevated access provider is active.
- As a **user browsing a protected folder that fails to list or is blocked by the OS/ROM**, I want clear feedback explaining whether the folder is genuinely empty, restricted by the OS/ROM, or failed due to an elevated-access error — along with a clear next step when applicable.
- As an **Android TV user**, I want any error, restriction guidance, or diagnostic status UI shown for protected directories to be fully navigable and legible with a D-pad remote.

## Functional Requirements
- **FR-01 (Complete Accessible Listing):** When elevated access is active and authorized, opening `Android/data` or `Android/obb` — or any subfolder inside them — must display all entries accessible to the elevated privilege level, not merely a restricted or partial view showing only one or two folders.
- **FR-02 (Removable & Multi-User Storage Support):** Protected directory listing under elevated access must work for primary internal storage, secondary/removable storage (SD card, USB) when present, and multi-user storage profiles.
- **FR-03 (Provider Consistency):** UFM Internal (built-in Local Wireless ADB) and external elevated managers (Shizuku, Porter, Shevery) must behave consistently when resolving, listing, and reporting errors for protected directories and their nested subfolders.
- **FR-04 (Subfolder Contents Accessibility):** Entering any listed app folder inside `Android/data` or `Android/obb` (and deeper nested subdirectories) must accurately display its files and subdirectories when readable under elevated access, including hidden entries (names starting with a dot) and accurate item metadata (file vs. folder, size, last-modified time) when available.
- **FR-05 (No Silent Error Swallowing):** Listing failures, timeouts, lost elevated connections, or unexpected errors when reading a protected directory must never be silently presented as a normal empty folder. The user must see an explicit error or restriction state distinguishing:
  1. A **genuinely empty folder** (successfully listed with zero entries),
  2. A **permission or OS/ROM restriction** (the system blocked access to that directory), and
  3. An **elevated access / listing error** (e.g., disconnected session, failed command, or unreadable response).
- **FR-06 (Diagnostic / Status Indicator for Restrictions):** When protected directory access is restricted by the OS/ROM or returns an error despite elevated access being enabled, the UI must surface a concise diagnostic/status indicator explaining the active elevated access state and why the folder cannot be listed, with a clear option to retry or pursue an alternative access method (such as system folder permission guidance) where supported.
- **FR-07 (Recovery After Provider Switch or Reconnect):** If the user switches elevated access providers, reconnects an interrupted session, or re-enables elevated access, previously failed or restricted protected-folder views must refresh accurately without continuing to serve a stale restricted or empty state.
- **FR-08 (Consistent Behavior Across Browser Modes):** Protected-folder listing, error distinction, restriction status feedback, and recovery must work identically across Standalone, Tabbed, and Twin Window browsers (including each pane independently in Twin Window mode).
- **FR-09 (Android TV Focus, Selection & Unfocused Readability Compliance):** Any new or updated diagnostic indicator, empty/error state action, or restriction guidance dialog displayed on Android TV must comply with the UFM Android TV UI standards:
  - **Focused State:** Every focusable control displays the standard high-contrast yellow focus highlight (respecting the active Colorblind Palette and leading-edge focus marker when enabled) with dark text and icons.
  - **Selected / Checked State (Unfocused):** Any selectable/checkable control visibly indicates its active selection even when unfocused (accent-tinted surface with a bright accent border and crisp white text, respecting the active Colorblind Palette).
  - **Unfocused State:** Every unfocused button or interactive control remains clearly legible with a visible frosted glass surface/outline and bright primary (white) text and icons — never unreadable dark or low-contrast grey text on a dark background.

## Non-Functional Requirements
- **NFR-01 (Responsiveness & Stability):** Resolving and listing protected directories must execute off the main UI thread so browsing never freezes or causes an ANR.
- **NFR-02 (Honest Reporting & Zero Data Loss):** Partial or failed listings must never trigger destructive assumptions (e.g., treating a failed listing as empty for clean-up or overwrite warnings).
- **NFR-03 (Performance):** Once a working protected storage view is established for a session, navigating between subfolders must remain fast and avoid unnecessary repeated probing.
- **NFR-04 (Accessibility & Localization):** All new user-facing error, empty, restriction, and diagnostic messages must be localizable and screen-reader accessible.

## Edge Cases & Error States
- Opening `Android/data` on devices/ROMs where one storage view appears readable but only exposes a subset of folders (e.g., the app's own folder or one or two packages) while another valid view exposes all app folders.
- Opening a subfolder inside `Android/data` or `Android/obb` that genuinely contains zero files vs. one whose contents are blocked by the OS/ROM vs. one that failed to load due to an error.
- Opening a protected directory containing hidden (dot-prefixed) files or folders, symbolic links, or special characters (spaces, quotes, Unicode) in names.
- Elevated access disconnecting mid-browse (e.g., wireless debugging turned off or Shizuku stopped) right before entering a subfolder.
- Switching between UFM Internal and Shizuku/Porter/Shevery while already inside `Android/data` or `Android/obb`.
- Accessing `Android/data` or `Android/obb` on a secondary SD card / USB drive or under a secondary Android user profile / work profile.
- Rapidly navigating into and back out of multiple protected folders in Tabbed or Twin Window mode.
- Opening a protected directory on an older Android version where elevated access is not strictly required or on a heavily restricted ROM where even elevated access is blocked for specific subdirectories.

## Out of Scope
- Bypassing OS security restrictions that genuinely forbid elevated shell access without root.
- Modifying how root-mode browsing works outside of keeping existing behavior intact.
- Changing how users pair or authorize UFM Internal, Shizuku, Porter, or Shevery during initial setup.
- Redesigning unrelated browser toolbars, file operations, or non-protected folder browsing.

## Success Criteria
- [ ] Under active elevated access, `Android/data` and `Android/obb` display all accessible app folders (not just 1–2 folders) on supported devices and Android versions.
- [ ] Entering an accessible app folder inside `Android/data` or `Android/obb` displays its actual files and subfolders (including hidden entries and accurate metadata when available) rather than appearing empty.
- [ ] A genuinely empty protected folder shows the empty state, whereas a permission/OS restriction shows restriction feedback and a listing failure shows an error state with retry/guidance options.
- [ ] Users see a clear diagnostic/status indicator when elevated access is enabled but restricted by the OS/ROM or failing to read a protected directory.
- [ ] Behavior is consistent between UFM Internal (built-in Local Wireless ADB) and Shizuku, Porter, and Shevery.
- [ ] Behavior is consistent across Standalone, Tabbed, and Twin Window browsers on both Mobile and Android TV, across Google Play, Amazon, and FOSS flavours.
- [ ] Reconnecting or switching elevated access providers clears any stale restricted/empty view and loads fresh contents.
- [ ] On Android TV, all affected error/status/guidance controls comply with the Focused, Selected/Checked, and Unfocused Readability standards (including Colorblind Palette support).
