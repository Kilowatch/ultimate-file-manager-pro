# Specification: Show / Hide File Extensions

## Overview
Users can toggle whether file extensions are displayed on file names across file browsing views in Ultimate File Manager Pro. This setting is available in the Onboarding Wizard (integrated at the top of the File Name Display step with clearly separated sections), in Settings, and as a quick toggle in file browser menus, giving users a cleaner file list when desired while keeping real file names intact for all file operations.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** All — Standalone, Tabbed, and Twin Window (for both Local/SAF and Network/Cloud browsers)

## User Stories
- As a user setting up the app for the first time (or re-running the setup wizard), I want to choose whether file extensions are shown or hidden right alongside my file name length display preference, with a live preview of how names will look.
- As a user who prefers a cleaner, less cluttered file list, I want to hide file extensions in file lists and grids while still seeing icons/thumbnails that identify each file type.
- As a power user, I want file extensions to be shown by default and to be able to quickly toggle them on or off from either Settings or the file browser toolbar/overflow menu without losing my place.
- As a user renaming, inspecting, or searching files with extensions hidden, I want Rename dialogs, File Properties/Details, and Search/Filter to continue showing and preserving the real file extension so I never accidentally corrupt or lose track of a file's type.

## Functional Requirements
- **FR-01 — Default State:** Showing file extensions MUST be enabled (`true`) by default on fresh installs and for existing users upgrading to this version.
- **FR-02 — Display-Only Stripping:** When file extensions are hidden, file names displayed in main file browsers (Local, SAF, Network/Cloud, Search results, Category mode, and Flat View) plus Recycle Bin and Favorites MUST omit the trailing file extension (including the dot).
- **FR-03 — Directories Unaffected:** Folder/directory names MUST NEVER have any portion stripped, even when a folder name contains one or more dots (e.g., `Backup.2026` or `com.example.app` always displays in full).
- **FR-04 — Real Names Preserved for Operations:** Hiding file extensions MUST be strictly visual in file listings. File operations, Rename dialogs, Batch Rename, File Properties/Details, Share/Open-With handling, Copy/Move conflict dialogs, Search matching, and Extension Filters MUST continue to display and operate on the real underlying file name and extension.
- **FR-05 — Onboarding Wizard Integration:** The existing File Name Display onboarding step MUST be organized into two clearly identified sections:
  1. **File Extensions** (placed at the top, before the long file name options) — lets the user choose between **Show Extensions** and **Hide Extensions** using two glass option cards (matching the Show Hidden Files onboarding style).
  2. **File Name Length / Display** (placed below) — contains the existing long file name display modes and marquee sub-options.
  - Both sections MUST be reflected immediately in the step's live preview (e.g., toggling extensions off removes `.docx` from the preview filename while keeping the selected wrapping/marquee/truncation behavior active).
  - In Reconfigure Mode, the onboarding step MUST pre-select the user's currently saved extension visibility preference.
- **FR-06 — Settings Integration:** The Settings screen MUST expose the Show / Hide File Extensions preference inside the existing **File Name Display** dialog (using the same two sections: **File Extensions** on top with two glass option cards, and **File Name Length / Display** below), updating the dialog preview in real time, reflecting the state in the Settings card subtitle, and persisting the choice immediately.
- **FR-07 — Browser Quick Toggle (Global & Per-Folder):** File browsers MUST provide a quick toggle to show or hide file extensions inside the **Sort & Filter sheet** (next to Show Hidden Files and Group by Date), supporting both **Global** and **Per-Folder** scope (just like Show Hidden Files), synchronized across all browser containers (Standalone, Tabbed, and Twin Window) and both Local/SAF and Network/Cloud browsers.
  - When applied with **Global** scope, it updates the global preference and clears any folder-specific extension override for the current folder.
  - When applied with **This Folder** scope, it saves a per-folder override so extensions can be hidden (or shown) for just that folder without affecting other folders or the global setting.
  - Navigating into a folder with an override applies that folder's setting; navigating to a folder without an override falls back to the global setting.
- **FR-08 — Immediate UI Refresh:** Toggling the preference in a browser quick menu or returning from Settings MUST immediately refresh visible file names (including across open tabs and both panes in Twin Window) without requiring an app restart or manual directory reload.
- **FR-09 — Settings Backup & Restore:** The Show / Hide File Extensions preference MUST be included in Settings Backup and Restore so it transfers seamlessly between devices. Old backups that do not contain this setting MUST restore cleanly without error, keeping the default (`shown`).
- **FR-10 — Localization:** All new user-facing labels, section headers, subtitles, and toggle descriptions MUST be localized via translatable string resources (no hardcoded English text).

## Non-Functional Requirements
- **NFR-01 — Performance:** Determining the display name (with or without extension) MUST be lightweight and execute with zero noticeable scroll jank on large directories (thousands of files) in list and grid views.
- **NFR-02 — Visual & Interaction Consistency:** All new or updated onboarding sections, settings rows, and menu items MUST match the app's unified UI/UX design language on both Mobile and Android TV.
- **NFR-03 — Android TV & D-Pad Accessibility:** Every new control in the Onboarding Wizard, Settings, and Browser menus MUST be fully D-pad focusable with clear focus indicators and logical focus order on Android TV.
- **NFR-04 — Accessibility:** New toggles and option cards MUST expose clear labels and checked/selected states for screen readers.

## Edge Cases & Error States
- **Dotfiles without an extension** (e.g., `.gitignore`, `.nomedia`, `.htaccess`): The leading dot denotes a hidden file, NOT an extension. The full name MUST remain displayed even when extensions are hidden.
- **Hidden files with an extension** (e.g., `.env.local`, `.config.json`): Only the trailing extension after the last dot (`.local`, `.json`) is hidden, displaying `.env` or `.config` — never an empty string.
- **Files with multiple dots & compound extensions:** Known compound extensions (`.tar.gz`, `.tar.bz2`, `.tar.xz`, `.tar.zst`, `.tar.br`, `.tar.lz4`, `.user.js`) are stripped completely (`archive.tar.gz` → `archive`), matching existing middle-truncation logic. For non-compound multi-dot filenames (e.g., `ProjectReport.v2.Final.docx`), only the final extension segment (`.docx`) is hidden, leaving `ProjectReport.v2.Final`.
- **Files with no extension** (e.g., `README`, `Makefile`, `LICENSE`): Displayed unchanged.
- **Files ending with a trailing dot** (e.g., `notes.`): Displayed unchanged (nothing after the dot to strip, and never produces an empty name).
- **Empty base name protection:** Display stripping MUST NEVER produce an empty or whitespace-only display name; if stripping would leave an empty string, display the original name.
- **Truncate Middle mode + Hidden Extensions:** When both "Truncate middle" and "Hide file extensions" are active, middle truncation operates on the extension-free display name cleanly without crashing or showing a phantom extension.
- **Duplicate visible names in the same folder** (e.g., `photo.jpg` and `photo.png` both displaying as `photo`): Both items MUST remain distinct, individually selectable, and openable as their respective files; sorting and selection MUST still key off the real file identity/path, not the display name.
- **Re-running Onboarding (Reconfigure Mode):** Must load the user's saved extension visibility state rather than resetting to default, and cancelling/backing out without saving must not overwrite the saved preference.

## Out of Scope
- Per-extension whitelist/blacklist rules (e.g., "hide `.jpg` but show `.pdf`").
- Standalone customizable toolbar icon for toggling extensions (the quick toggle lives in the Sort & Filter sheet).
- Secondary utility screens outside the confirmed scope: Vault, Archive Viewer, Duplicate Finder, and Large Files Finder continue showing full filenames.
- Hiding extensions inside Rename dialogs or automatically re-appending hidden extensions during rename.
- Changing how files are sorted by file type or extension.

## Success Criteria
- [ ] On a fresh install or upgrade, file extensions are shown by default everywhere.
- [ ] Onboarding Wizard's File Name Display step presents two clearly labeled sections — **File Extensions** on top and **File Name Length / Display** below — with a live preview that updates immediately when toggling extensions or changing length mode, on both Mobile and Android TV.
- [ ] Users can toggle Show / Hide File Extensions from Settings (Display / File Name Display) and from the file browser toolbar / overflow menu across Standalone, Tabbed, and Twin Window modes (Local/SAF and Network/Cloud).
- [ ] When hidden, file extensions disappear from file lists and grids immediately while folders, dotfiles, and extensionless files remain intact and non-empty.
- [ ] Rename dialogs, File Properties/Details, and Search/Filter continue to show and preserve real file names and extensions.
- [ ] The preference persists across app restarts and is included in Settings Backup & Restore.
