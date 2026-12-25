# Specification: Notification Badges for Favorite Folders (Issue #107)

## Overview
Add opt-in **new-file notification badges** for local and SAF favorite folders so users can tell at a glance when new files (such as voicemail recordings, downloads, or incoming documents) have arrived without manually opening each folder. Monitored favorite folders display a numeric count badge on their UFM Main Menu tiles (including inside and aggregated on Custom Tiles), on the Favorites home screen widget, and on Android device Home Screen pinned shortcuts, clearing automatically when the folder is opened or manually marked as seen.

## Platform & Flavour Scope
- **Platforms:** Both Mobile (phones/tablets) and Android TV (full badge display and configuration on both; device Home Screen widget and pinned shortcut badge updates apply to Mobile launchers, while Android TV displays badges on UFM Main Menu tiles, Custom Tiles, and TV channel cards where supported).
- **Store Flavours:** All — Google Play, Amazon Appstore, and FOSS (F-Droid). Zero proprietary or GMS-dependent services.
- **Browser Modes (if applicable):** All — Standalone, Tabbed, and Twin Window (opening a monitored favorite folder in any browser mode clears its unseen badge).

## User Stories
- As a **mobile user** who receives automated recordings (e.g., voicemail/answering machine files) in a specific folder, I want an opt-in badge on that favorite folder's tile and home screen shortcut so I immediately know when new files have arrived even if I missed the recording app's sound.
- As a **power user** with many favorites, I want badge monitoring to be opt-in per favorite folder so noisy folders (like `Downloads` or `DCIM`) do not clutter my home screen with unwanted badges.
- As a **user who organizes tiles into Custom Tiles**, I want a Custom Tile containing monitored favorite folders to surface the badge count on the parent Custom Tile as well as on the individual favorite tiles inside it.
- As a **user checking for new files while UFM is closed**, I want an optional per-folder background monitoring toggle with an Android status-bar notification so I am alerted when new files arrive and my home screen shortcut/widget badges stay up to date.
- As an **Android TV user**, I want to enable, view, and clear favorite folder badges using only a D-pad remote with clear focus highlights, readable controls, and Colorblind Palette support.

## Functional Requirements

### Per-Favorite Opt-In & Configuration
- **FR-01 (Opt-In Monitoring Toggle):** Provide a per-favorite-folder toggle (**Notify on new files** / **Show new-file badge**) that is **OFF by default** when adding a new favorite folder or editing an existing favorite folder in Manage Favorites.
- **FR-02 (Eligible Favorites Scope):** Limit badge monitoring controls to **local storage** and **SAF (Storage Access Framework)** favorite **folders**. Hide or disable the monitoring option (with a brief explanatory label if shown) for individual file favorites, storage-root tiles, and network/cloud favorites.
- **FR-03 (Optional Per-Folder Background Monitoring & System Notification):** When badge monitoring is enabled for a favorite folder, provide a secondary opt-in toggle (**Background monitoring & notification**) — also **OFF by default** — that enables periodic/background detection while UFM is closed and posts an Android status-bar notification when new files are detected.
- **FR-04 (Baseline Snapshot on Enable):** Enabling badge monitoring on a favorite folder establishes the folder's current direct child files as the baseline ("seen") state so pre-existing files do not immediately trigger a false badge.

### New-File Detection & Counting
- **FR-05 (Direct-Child File Detection):** Count only **new direct child files** added to the monitored folder since the last seen state. Subfolders created inside the folder and files inside nested subfolders are not counted.
- **FR-06 (Ignore Hidden & Temporary Files):** Ignore hidden files (names starting with `.`, such as `.nomedia`) unless the user has UFM's "Show hidden files" setting enabled, and ignore zero-byte or in-progress temporary files when appropriate so incomplete writes do not create spurious counts.
- **FR-07 (On-Demand Foreground Refresh):** Whenever the user opens or resumes the UFM Main Menu (or returns from a folder/Custom Tile, or pulls to refresh), scan all monitored favorite folders and update their unseen counts without blocking UI interaction.
- **FR-08 (Background Detection — When Enabled):** For folders with background monitoring enabled, detect newly added files while UFM is in the background, update the unseen count, refresh pinned home screen shortcuts and the Favorites widget, and post/update a grouped or per-folder Android notification showing the folder name and new file count. Tapping the notification opens that favorite folder directly and clears its badge.
- **FR-09 (Count Accuracy on Deletion):** If a previously detected unseen file is deleted or moved out of the folder before the user opens it, decrement (or clear) the unseen count on the next scan so the badge never displays a stale count for files that no longer exist.

### Badge Display Surfaces
- **FR-10 (UFM Main Menu Favorite Tiles):** Display a high-contrast numeric badge pill on the corner of each monitored favorite folder tile on the UFM Main Menu whenever its unseen count is greater than 0. Format counts `1`–`99` as the exact number and `100+` as `99+`. Hide the badge completely when the count is `0`.
- **FR-11 (Custom Tiles Aggregation & Inner Tiles):** When one or more monitored favorite folders are placed inside a Custom Tile:
  - Display an aggregated numeric badge (sum of unseen counts across contained monitored favorites, capped at `99+`) on the parent Custom Tile on the UFM Main Menu.
  - Display each monitored favorite's individual numeric badge inside the Custom Tile view.
- **FR-12 (Favorites Home Screen Widget):** Display the numeric badge on monitored favorite folder items inside the Android home screen Favorites widget whenever their unseen count is greater than 0, and update the widget whenever counts change or clear.
- **FR-13 (Device Home Screen Pinned Shortcuts):** When a monitored favorite folder is pinned to the Android device Home Screen (Mobile), reflect its unseen badge on the shortcut (via updated shortcut icon badge overlay and/or launcher-supported notification badge where the launcher supports it) and clear it when the folder is seen.

### Clearing & Manual Control
- **FR-14 (Clear on Open):** Opening a monitored favorite folder — whether from the UFM Main Menu tile, a Custom Tile, the Favorites widget, a device Home Screen pinned shortcut, a status-bar notification, or by navigating directly into that folder in Standalone, Tabbed, or Twin Window mode — immediately marks all current direct child files in that folder as seen, clears its badge to `0`, dismisses any associated status-bar notification, and updates all badge surfaces (Main Menu, parent Custom Tile, widget, pinned shortcut).
- **FR-15 (Manual "Mark as Seen"):** Provide a manual **Mark as seen** action (e.g., via long-press / context menu on a badged favorite tile or in Manage Favorites) that resets the folder's unseen count to `0` and updates its baseline without requiring the user to open the folder.

### Backup, Permissions & TV Standards
- **FR-16 (Settings Backup & Restore):** Include each favorite's badge monitoring preferences (monitoring enabled, background monitoring enabled) in UFM's Settings Backup & Restore so configuration transfers cleanly across devices without breaking compatibility with older backups.
- **FR-17 (Notification Permission Handling):** On Android 13+, request notification permission gracefully only when the user enables background monitoring & notifications for a favorite folder. If denied, keep in-app badges working and inform the user clearly without crashing or repeatedly prompting.
- **FR-18 (Android TV Focus, Selection & Unfocused Readability):** Every new or updated Android TV control (favorite edit/manage dialogs, monitoring toggles, context menu actions, and badged Main Menu / Custom Tile cards) must comply with UFM's Android TV UI standards:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** Active toggles/chips visibly highlighted when unfocused using an accent-tinted surface + 2dp bright accent border with crisp white text (respecting Colorblind Palette).
  - **Unfocused State:** Frosted glass surface/outline with bright white text and icons — never unreadable dark/grey text on dark glass.
- **FR-19 (Colorblind Palette & Theme Support):** Badge colors must maintain high contrast across Light, Dark, AMOLED, and all Colorblind Palette modes so the badge number is always legible at a glance.

## Non-Functional Requirements
- **NFR-01 (Zero Idle Battery Overhead by Default):** When no favorite folder has background monitoring enabled, UFM must schedule zero background work and consume zero background battery for badge tracking.
- **NFR-02 (Responsive Main Menu):** On-demand folder scans on Main Menu open/resume must run asynchronously off the main thread and complete quickly (target < 300 ms for up to 10 monitored local folders) without causing frame drops or ANRs.
- **NFR-03 (Battery-Friendly Background Checks):** When background monitoring is enabled for one or more folders, background detection must respect Android power management (Doze/App Standby) and avoid holding persistent wake locks or causing excessive battery drain.
- **NFR-04 (Privacy & Offline Operation):** All folder inspection and baseline tracking must remain 100% on-device with zero external network calls.
- **NFR-05 (Accessibility):** Badged tiles, widget items, and dialogs must provide descriptive content descriptions (e.g., `"Voicemail, 3 new files"`) for screen readers (TalkBack).
- **NFR-06 (Localization):** All new UI labels, toggles, menu actions, notification text, and accessibility announcements must be localized through string resources with zero hardcoded English strings.

## Edge Cases & Error States
- **Folder deleted, unmounted, or renamed externally:** If a monitored local/SAF folder is missing or its storage volume (e.g., SD card / USB OTG) is unmounted, fail silently without crashing, show no badge (or clear stale badge), and resume monitoring automatically if the folder/volume becomes accessible again.
- **Revoked SAF permission:** If a monitored SAF folder loses persisted URI permission, skip it gracefully during scans without crashing and show a non-intrusive indicator in Manage Favorites if the user edits it.
- **Large folders (thousands of files):** Scanning a monitored folder with thousands of files must remain non-blocking, avoid excessive memory usage, and cap the displayed badge at `99+`.
- **Rapid burst of new files:** If an external app writes multiple files in quick succession (e.g., burst downloads or multiple recordings), coalesce updates so notifications and widget/shortcut refreshes do not spam the user or launcher.
- **Folder already open when a new file arrives:** If the user is actively viewing the monitored folder in UFM when a new file is written, do not leave a stale unseen badge once the user navigates back to the Main Menu.
- **Duplicate favorites pointing to the same folder:** If two favorites reference the same folder path, opening the folder clears the badge on all matching entries consistently.
- **Favorite removed or monitoring turned off:** Removing a favorite or turning off its monitoring toggle immediately clears its stored baseline/unseen state, cancels any pending notification for that folder, and cancels background monitoring if no other folders have it enabled.
- **Launcher shortcut update limitations:** On third-party Android launchers that ignore or restrict pinned shortcut icon updates or launcher badge dots, UFM must degrade gracefully without errors while continuing to show accurate badges inside UFM and on the Favorites widget.
- **Device reboot:** If background monitoring is enabled for one or more favorite folders, monitoring resumes automatically after device reboot without requiring the user to manually reopen UFM.

## Out of Scope
- Monitoring **network or cloud** favorite folders (SMB, FTP, SFTP, WebDAV, RClone cloud drives).
- Monitoring **individual file** favorites or storage-root tiles.
- Recursive monitoring of **nested subfolders** (only direct child files are counted).
- Per-file "read/unread" tracking inside the folder (the badge clears for the entire folder upon opening it or marking it as seen).
- Custom per-folder notification sounds, vibration patterns, or file-type/regex filters (may be considered in a future enhancement).

## Success Criteria
- [ ] Users can toggle **Notify on new files** (and optional **Background monitoring & notification**) per local or SAF favorite folder when adding or editing a favorite; both default to OFF.
- [ ] Enabling monitoring on a folder with existing files displays no badge until a genuinely new direct child file is added.
- [ ] Adding `N` new direct child files to a monitored folder displays a badge with `N` (or `99+` when `N > 99`) on the UFM Main Menu favorite tile, on any parent Custom Tile (aggregated), on the Favorites widget, and on the Mobile pinned Home Screen shortcut.
- [ ] Opening the monitored folder from any entry point (Main Menu, Custom Tile, widget, pinned shortcut, notification, or Standalone/Tabbed/Twin Window browser) immediately clears the badge to `0` across all surfaces and dismisses any active notification.
- [ ] Using **Mark as seen** clears the badge across all surfaces without opening the folder.
- [ ] With background monitoring enabled for a folder and UFM closed, adding a new file triggers an Android status-bar notification and updates the widget/shortcut badge; with background monitoring disabled for all folders, zero background work is scheduled.
- [ ] Missing/unmounted folders, revoked SAF permissions, and deleted unseen files are handled cleanly with zero crashes or stale counts.
- [ ] All Android TV dialogs, toggles, and badged tiles meet UFM's Focused (yellow highlight + dark text/icons), Selected/Checked (unfocused accent surface + 2dp accent border + white text), and Unfocused (frosted glass + crisp white text/icons) standards, respecting Colorblind Palette.
- [ ] Monitoring preferences survive Settings Backup & Restore cleanly and remain backward-compatible with older backups.
- [ ] All new strings are localized and TalkBack announces unseen file counts on badged tiles.
