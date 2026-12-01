# Specification: Configurable Index Indicator & Automatic Everywhere Indexing

## Overview
This feature introduces two closely related improvements to storage indexing:
1. **Configurable Index Indicator (Lightning Bolt Badge):** Give users control over the lightning bolt indexed badge shown on files and folders in the file browser—disabled by default on fresh installs, configurable in the Quick Setup Wizard and Settings, and backwards-compatible (enabled by default) for users upgrading from previous versions.
2. **Automatic Everywhere Index Synchronization:** Ensure already-indexed local storages (internal storage, SD cards, and USB OTG) stay automatically up-to-date whenever files or folders change—whether modified inside the app across any tool/browser mode or externally by other apps/in the background—eliminating the need to trigger manual index syncs.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** All local/storage file browsing modes — Standalone, Tabbed, and Twin Window — across all view layouts (list, compact, grid, grid overlay, and TV list/grid), plus all in-app tools that create or modify local files

## User Stories
- As a new user running the Quick Setup Wizard, I want to choose whether to show or hide the lightning bolt index indicator on files and folders (defaulting to off) so that my file browser looks as clean or informative as I prefer from the start.
- As a user who skips the Quick Setup Wizard with defaults, I want the lightning bolt index indicator to remain disabled by default so that the default experience stays uncluttered.
- As a user in Settings, I want a toggle under Browsing / Display settings to enable or disable the lightning bolt index indicator at any time so that I can change my preference later without re-running the wizard.
- As an existing user upgrading from a previous version of the app, I want my lightning bolt index indicator to remain enabled automatically after updating so that my existing UI does not unexpectedly change.
- As a user backing up and restoring my app settings across devices, I want my index indicator preference to be included in settings backup and restore so that my preference carries over seamlessly.
- As a user performing file operations anywhere in the app (browsing, Twin Window transfers, archive extraction, Vault, Document Scanner, Recycle Bin, downloads, or editors), I want the storage index to update automatically so that search results, folder sizes, and index badges are always accurate without needing to tap manual sync.
- As a user whose files are added, renamed, moved, edited, or deleted by other apps (or while UFM is in the background), I want the index for my indexed storages to reconcile those changes automatically so I never see stale search results or outdated folder stats.
- As an Android TV user, I want full D-pad navigation and TV-optimized layouts for both the Quick Setup Wizard step and the Settings toggle so that the feature is just as easy to use with a remote control.

## Functional Requirements

### Part A — Configurable Index Indicator (Lightning Bolt Badge)
- **FR-01 — Default State for New Installs:** On a fresh installation of the app, the file/folder lightning bolt index indicator must be disabled by default.
- **FR-02 — Backwards Compatibility for Upgrading Users:** When an existing user upgrades from a previous version (where the preference was not previously stored), the lightning bolt index indicator must remain enabled by default so prior behavior is preserved.
- **FR-03 — File Browser Indicator Visibility:** When the setting is disabled, the lightning bolt badge must not be displayed on any file or folder item in the file browser across all view styles (list, compact, grid, grid overlay, TV) and all container modes (Standalone, Tabbed, Twin Window). When enabled, the lightning bolt badge must display on indexed files and folders exactly as before.
- **FR-04 — Non-File-Browser Indicators Unchanged:** Toggling this setting must not hide or alter the lightning bolt indicator in the Search drive picker or the Storage Indexer management screen. Indexing functionality itself (background indexing, instant search, indexed folder sizes) must remain completely unaffected regardless of whether the badge is shown or hidden.
- **FR-05 — Quick Setup Wizard Step:** Add a dedicated step to the Quick Setup Wizard on both Mobile and Android TV allowing the user to enable or disable the lightning bolt index indicator, with a clear explanation and visual preview/indication of what the badge represents.
- **FR-06 — Setup Wizard Defaults & Skip Behavior:** In the Quick Setup Wizard, the step must default to disabled for new users (and show the user's current saved preference when launched in Reconfigure mode from Settings). Tapping "Skip" / "Skip with defaults" must apply the disabled default for new installs without overriding an already-configured value if the user backs out or reconfigures.
- **FR-07 — Setup Wizard Step Count:** The step counter displayed across the Quick Setup Wizard must accurately reflect the added step on both Mobile and Android TV.
- **FR-08 — Settings Toggle:** Add an enable/disable toggle for the lightning bolt index indicator in Settings under Browsing / Display toggles (alongside Hidden Files, Scrolling Text, etc.) on both Mobile and Android TV.
- **FR-09 — Immediate Effect:** Changing the toggle in Settings (or finishing the Quick Setup Wizard in Reconfigure mode) must take effect immediately when returning to any open or newly opened file browser view, without requiring an app restart.
- **FR-10 — Settings Backup & Restore:** Include the index indicator preference in the Settings Backup and Restore feature, while remaining backwards compatible with older backup files that do not contain this setting.
- **FR-11 — Localization:** All new user-facing text (wizard title, description, options, settings label/subtitle, backup label) must be translatable and synced across all supported app languages.

### Part B — Automatic Everywhere Index Synchronization
- **FR-12 — Complete In-App Mutation Coverage:** Every in-app operation that creates, modifies, renames, moves, copies, deletes, compresses, extracts, downloads, restores, recycles, encrypts/decrypts, scans, or saves local files or folders on an already-indexed storage must automatically update the index—across Standalone, Tabbed, Twin Window, and all auxiliary tools (such as Archive/Extract, Recycle Bin, Vault, Document Scanner, Text/Code Editor, Media/PDF Tools, and Network-to-Local transfers).
- **FR-13 — External & Background Local Change Detection:** Changes made outside the app (by other apps, system downloads, camera captures, or USB/PC transfers) to any already-indexed local storage (internal storage, SD card, USB OTG) must be detected and synchronized into the index automatically—both while the app is running and when returning to the app after background/closed periods.
- **FR-14 — Folder & Directory Consistency:** Automatic index updates must accurately reflect both file changes and directory changes (new folders, renamed folders, moved folder trees, deleted folders, and updated parent folder sizes/counts) without leaving orphaned or duplicate index entries.
- **FR-15 — Live UI & Search Freshness:** After automatic index updates occur, search results, folder sizes, and (when enabled) lightning bolt indicators must reflect the updated index state without requiring a manual refresh or app restart.
- **FR-16 — Respect Indexed-Only Scope:** Automatic synchronization must apply only to storages that are already indexed; it must not unexpectedly trigger full indexing on unindexed storages.
- **FR-17 — Manual Re-index Preserved as Fallback:** Existing manual Re-index / Refresh Index actions must remain available as an optional fallback for users who want to force a full rebuild.

## Non-Functional Requirements
- **NFR-01 — UI Scrolling Performance:** Checking the index indicator preference while binding file list items must not introduce noticeable scrolling jank or I/O overhead.
- **NFR-02 — Battery & Background Efficiency:** Automatic change synchronization must coalesce/debounce rapid bursts of filesystem changes (such as bulk copies, extractions, or downloads) so it does not cause excessive battery drain, CPU spikes, ANRs, or database lock contention.
- **NFR-03 — UI/UX Consistency:** The new Quick Setup Wizard step and Settings toggle must match the app's existing visual design language on both Mobile (frosted glass, Material 3, edge-to-edge, AMOLED support) and Android TV (D-pad focusable cards/buttons, TV safe margins).
- **NFR-04 — Accessibility:** All interactive controls in the wizard step and Settings toggle must have clear labels, content descriptions, and keyboard/D-pad focus order.
- **NFR-05 — Reliability:** Automatic index updates must handle removable storage unmounts (SD card / USB OTG), permission restrictions, and concurrent file operations gracefully without crashing or corrupting the index.

## Edge Cases & Error States
- **Upgrade detection without false positives:** An upgrading user who previously completed onboarding (or has existing app data/preferences from an older version) must default to **enabled** for the lightning bolt indicator, whereas a brand-new install must default to **disabled**.
- **Re-running the Quick Setup Wizard (Reconfigure mode):** If an upgrading user (or a user who manually enabled the setting) re-opens the Quick Setup Wizard from Settings, the wizard step must pre-select their current active state rather than resetting it to disabled.
- **Restoring an older backup:** Importing a settings backup created by an older version of the app (which does not include this setting) must succeed without errors and must not crash or corrupt preferences.
- **Restoring a newer backup on a new device:** Importing a settings backup that explicitly includes this preference must apply the backed-up value (enabled or disabled) accurately.
- **Open tabs & Twin Window panes:** When the indicator setting is toggled in Settings or when files are changed in one pane/tab, all open tabs and Twin Window panes must reflect the updated state.
- **Unindexed drives/folders:** When the indicator setting is enabled, files and folders on unindexed storages must still not show the lightning bolt badge, and changes on unindexed storages must not trigger automatic indexing.
- **Bulk operations (thousands of files):** Copying, moving, extracting, or deleting large directories must update the index efficiently without freezing the UI or triggering repeated redundant scans.
- **Non-media & hidden files changed externally:** External changes to non-media files (e.g., APKs, ZIPs, PDFs, documents, folders) and hidden files on indexed storages must be reconciled reliably, not only standard photos/videos/audio.
- **Removable storage detach/reattach:** If an indexed SD card or USB OTG drive is unmounted or disconnected while changes are being watched or synced, the app must cleanly pause/release monitoring and resume reconciliation when the drive is reattached.
- **Cross-storage moves:** Moving files or folders between an indexed storage and an unindexed storage (or between two different indexed storages) must remove entries from the source index and add entries to the destination index as appropriate.

## Out of Scope
- Changing or disabling the core indexing capability itself, or auto-indexing storages that the user has not opted to index.
- Automatic background/push synchronization for remote Network or Cloud storages (SMB, FTP, SFTP, WebDAV, RClone).
- Hiding or toggling the lightning bolt indicator in the Search drive selector or on the Storage Indexer screen.
- Changing or removing the lightning bolt icon from Icon Customization / Icon Pack Export.
- Adding per-drive or per-folder index indicator visibility controls.

## Success Criteria
- [ ] Fresh install defaults to the lightning bolt index indicator being disabled in all file browser views.
- [ ] Upgrading from a previous version preserves the lightning bolt index indicator as enabled without requiring user action.
- [ ] Quick Setup Wizard includes the index indicator step on both Mobile and Android TV, with accurate step numbering, defaulting to disabled on fresh install and preserving the current setting in Reconfigure mode.
- [ ] Skipping the Quick Setup Wizard on a fresh install leaves the index indicator disabled.
- [ ] Settings includes a working enable/disable toggle under Browsing / Display on both Mobile and Android TV.
- [ ] Toggling the setting immediately shows/hides the lightning bolt badge across Standalone, Tabbed, and Twin Window file browsers (all view layouts), while leaving Search drive picker and Storage Indexer badges unaffected.
- [ ] Settings Backup and Restore exports and imports the preference cleanly and remains compatible with older backups.
- [ ] All in-app file/folder mutations across Standalone, Tabbed, Twin Window, and auxiliary tools automatically update the index for already-indexed local storages without requiring manual sync.
- [ ] External and background file/folder changes (including non-media files and directories) on already-indexed local storages are automatically reconciled into the index without manual sync.
- [ ] Bulk operations and removable storage disconnect/reconnect events are handled smoothly without UI freezes, crashes, or stale/orphaned index entries.
- [ ] Unindexed storages remain unindexed on changes, and manual Re-index remains available as a fallback.
- [ ] All new strings are localized across all supported languages.
