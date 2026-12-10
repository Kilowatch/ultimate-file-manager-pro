# Specification: SMB Sort & Filter Enforcement and Advanced Sync New-File Triggering

## Overview
This specification addresses two functional defects reported in UFM:
1. Per-folder and global Sort & Filter settings (sort order, direction, folders-first grouping, and active file filters) are not consistently applied when browsing SMB servers.
2. Advanced Sync profiles fail to trigger and synchronize when new files appear in monitored folders across instant/real-time monitoring, scheduled runs, subfolders, and background/app-closed states.

Fixing both ensures predictable file organization on SMB shares and reliable automatic synchronization of newly added files.

## Platform & Flavour Scope
- **Platforms:** Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon Appstore, FOSS / F-Droid)
- **Browser Modes:** Standalone, Tabbed, and Twin Window (for SMB Sort & Filter); background & foreground app lifecycle (for Advanced Sync)

## User Stories
- As a power user browsing an SMB server, I want my global and per-folder sort order, sort direction, folders-first preference, and active file filters to be applied consistently in both SMB Server mode and Share mode so that remote directories display in the exact order and filtered view I configured.
- As a user switching between Standalone, Tabbed, and Twin Window views on an SMB server, I want my custom sort and filter preferences to persist and take effect identically in every browser mode.
- As a user with an enabled Advanced Sync profile, I want newly created, copied, moved, or downloaded files in the watched folder (or any of its subfolders) to automatically trigger synchronization—even when the app is in the background or closed—so my files stay up to date without manual intervention.
- As a user relying on scheduled Advanced Sync, I want periodic sync runs to reliably detect and transfer newly added files in both the root watched folder and its subfolders.

## Functional Requirements

### Part 1: SMB Custom Sort & Filters
- **FR-01:** When listing directory contents on an SMB connection—in both **Server mode** (browsing server root and navigating into shares/subfolders) and **Share mode** (connecting directly to a specific share)—UFM must apply the active Sort & Filter configuration before presenting items to the user.
- **FR-02:** Per-folder custom sort and filter settings (when saved for a specific SMB folder path) must take precedence over global default sort and filter settings, matching local storage behavior.
- **FR-03:** When no per-folder override exists for an SMB path, global Sort & Filter settings (sort field such as name/date/size/type, ascending/descending direction, folders-first, hidden files visibility, and active file filters) must be applied.
- **FR-04:** Changing sort order, direction, or active filters while inside an SMB folder must immediately re-sort and re-filter the displayed list, and saving a per-folder sort configuration must persist and reload reliably upon revisiting that folder, refreshing, or navigating back/up.
- **FR-05:** Per-folder sort keys for SMB paths must normalize consistently between SMB Server mode and Share mode (avoiding mismatched or duplicated share-name path segments) so saved settings are reliably found and applied.
- **FR-06:** SMB Sort & Filter behavior must be identical across all three browser containers: Standalone, Tabbed, and Twin Window (including independent per-pane sort/filter state in Twin Window).
- **FR-07:** At the SMB Server mode root (listing available shares on a server), sort settings must apply cleanly without breaking share discovery or hiding valid shares due to file-only filters.

### Part 2: Advanced Sync New-File Detection & Triggering
- **FR-08:** When an Advanced Sync profile is enabled with instant / real-time monitoring, adding a new file to the watched source folder—whether via creation, copy, move, download, camera capture, or atomic temp-file rename—must automatically trigger synchronization of the new file.
- **FR-09:** New-file detection for Advanced Sync must monitor subfolders recursively inside the watched folder, including newly created subfolders that appear after monitoring starts, so files added at any nesting depth trigger synchronization.
- **FR-10:** Instant / real-time Advanced Sync must continue detecting new files and triggering syncs when UFM is in the background or closed, and must automatically resume monitoring after device reboot or app process restart when enabled profiles exist.
- **FR-11:** Scheduled Advanced Sync runs must reliably detect and sync newly added files in both the watched root folder and all included subfolders, honoring the profile's sync direction, conflict policy, and include/exclude filter rules.
- **FR-12:** Rapid bursts of new files (e.g., multiple photos saved or a folder copied into the watched directory) must be debounced/coalesced so files are not missed and incomplete/in-progress writes are not synced prematurely.
- **FR-13:** Disabled or paused Advanced Sync profiles must not trigger syncs on new files; re-enabling a profile must immediately resume detection and scheduled execution.
- **FR-14:** Advanced Sync profile constraints (such as Wi-Fi-only, charging-only, or battery conditions) must be respected when triggering on new files—deferring execution until conditions are met rather than silently dropping the pending sync.

## Non-Functional Requirements
- **NFR-01 (Performance):** Applying sort and filter rules on SMB directories with thousands of entries must not block the UI thread or cause noticeable frame drops during navigation or refresh.
- **NFR-02 (Battery & Resource Efficiency):** Background and recursive folder monitoring for Advanced Sync must minimize battery drain and wake locks, avoiding busy-polling loops and coalescing bursts of file system events.
- **NFR-03 (Reliability & Persistence):** Per-folder SMB sort/filter preferences and pending Advanced Sync triggers must survive app restarts and configuration changes without data loss.
- **NFR-04 (Android TV Compliance):** Any Android TV UI interactions involved in configuring or viewing SMB Sort & Filter or Advanced Sync must preserve the UFM Android TV Focus & Button Readability Standard: yellow focus highlight with high-contrast dark text/icons when focused, clearly visible accent-tinted surface + 2dp accent border with white text when selected/checked and unfocused, and readable frosted glass with bright white text/icons when unfocused (respecting the active Colorblind Palette).

## Edge Cases & Error States
- **SMB Server mode root vs. share subfolder:** File-type or size filters active in a session must not hide top-level SMB shares when navigating up to the server root.
- **SMB path formatting variations:** Trailing slashes, leading slashes, mixed path separators, or Server-mode share prefixes must not cause per-folder sort/filter lookups to miss saved preferences.
- **Empty or inaccessible SMB folders:** Applying sort/filter on an empty directory or after a transient network timeout must gracefully show the empty/error state without crashing or resetting saved preferences.
- **Atomic file writes / partial downloads:** Apps that write a temporary file (e.g., `.tmp` / `.part`) and rename it into the watched folder must still trigger Advanced Sync once the final file is committed, without attempting to sync half-written files.
- **Newly created nested folders:** Creating a new subfolder inside an already-watched folder and immediately placing files inside it must be detected without requiring the user to restart the app or re-save the sync profile.
- **Network unavailable during instant sync trigger:** If a new file is detected while offline or when the sync target is unreachable, the trigger must be queued/retried according to sync constraints rather than silently lost.
- **Storage permissions revoked or folder deleted:** If the watched folder is deleted or storage access is revoked, Advanced Sync must fail gracefully, record a clear status/error in sync history, and avoid crash loops.
- **Duplicate/concurrent triggers:** If an instant trigger fires while a scheduled or previous sync for the same profile is already running, the subsequent sync must be queued or merged so newly added files are still picked up without race conditions.

## Out of Scope
- Smart Sort automated file organization rules on SMB servers.
- Sort & Filter behavior changes for non-SMB network/cloud protocols (SFTP, FTP, WebDAV, Cloud) unless shared indirectly without altering their existing behavior.
- Redesigning the Sort & Filter or Advanced Sync user interfaces.
- Adding new sync protocols, new sort criteria, or new filter types beyond those already supported by UFM.

## Success Criteria
- [ ] On Mobile and Android TV, global and per-folder Sort & Filter settings (sort field, direction, folders-first, hidden files, and file filters) are consistently applied when browsing SMB servers in both Server mode and Share mode.
- [ ] SMB Sort & Filter preferences persist and behave identically across Standalone, Tabbed, and Twin Window browser modes.
- [ ] Adding a new file (create, copy, move, download, or atomic rename) to an Advanced Sync watched folder triggers synchronization automatically in instant/real-time mode.
- [ ] Adding a new file inside existing or newly created subfolders of a watched folder triggers synchronization automatically.
- [ ] Instant Advanced Sync detects new files and triggers synchronization when UFM is in the background or closed, and resumes after reboot/restart.
- [ ] Scheduled Advanced Sync runs reliably detect and synchronize newly added files in both root and nested subfolders.
- [ ] Burst file additions and offline/constraint-deferred triggers synchronize cleanly without missing files or syncing incomplete writes.
- [ ] All Android TV focus, selected/checked, and unfocused readability states remain compliant for any touched or verified UI flows.
