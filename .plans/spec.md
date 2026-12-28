# Specification: Show Configurable Recent Files on Home Page (Mobile)

**Reference:** GitHub Issue #100 — *[Feature] Option to Show up to 5 recent files on the home page* (extended to allow a user-configurable count from 1 to 200, default 5)

## Overview
Add an optional, mobile-only home page section that displays a configurable number of recent files (default **5**, customizable from **1** up to **200**) directly on the Main Menu inside a new dedicated **Recent Files** category. Each recent file entry displays a preview or thumbnail (with a file-type fallback icon when no thumbnail is available), the file name, and a quick tap-to-open action. The feature is disabled by default—keeping the new category completely hidden from the Main Menu until the user explicitly enables it in Settings.

## Platform & Flavour Scope
- **Platforms:** Mobile only (excluded from Android TV)
- **Store Flavours:** All mobile flavours (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (Main Menu / Home Page — Modern Categorized view mode only)

## User Stories
- As a mobile UFM user, I want an optional setting to display recent files on the home page so that I can jump back into my latest files with a single tap without opening the full Recent Files screen.
- As a mobile UFM user, I want to customize how many recent files appear on the home page (any custom number starting from 1, with a sensible default of 5) so that I can tailor the section size to my workflow.
- As a mobile UFM user who prefers a minimal home page, I want this feature to be disabled by default and the Recent Files category completely hidden when disabled so my Main Menu stays uncluttered.
- As a mobile UFM user, I want each recent file on the home page to show a thumbnail preview (or a clear file-type fallback icon) alongside the file name so that I can visually recognize the file before tapping to open it.
- As a mobile UFM user organizing my Main Menu, I want the new Recent Files category to behave like other built-in categories (collapsible and reorderable, placed below Storage by default) so that my home page layout remains consistent and customizable.

## Functional Requirements

### 1. Settings Toggle, Custom Count & Default State
- **FR-01:** Provide a mobile-only setting toggle in Settings (e.g., *"Show recent files on home page"*) that controls whether the Recent Files category appears on the Main Menu.
- **FR-02:** The setting MUST be **disabled (`false`) by default** on fresh installs and for existing users upgrading to this version.
- **FR-03:** On Android TV, neither the home page recent files toggle nor its count setting MUST be shown in Settings, and the home page Recent Files category MUST NOT appear on the TV Main Menu.
- **FR-04:** Changing the toggle or the configured file count MUST take effect immediately upon returning to the Main Menu without requiring an app restart.
- **FR-05:** If the underlying Recent Files feature/tracking is disabled in Settings, the UI MUST clearly communicate the dependency (either disabling/noting the dependency on the toggle or informing the user inside the category) rather than silently showing an unexplained empty section.
- **FR-05a:** Provide a mobile-only setting (visible when *"Show recent files on home page"* is enabled) allowing the user to configure the maximum number of recent files displayed on the home page:
  - Default value MUST be **5**.
  - Users MUST be able to enter a custom integer from **1** up to the supported maximum (**200**, matching UFM's recent files history limit), optionally aided by quick-select presets.
  - Invalid entries (blank, zero, negative, non-numeric, or above the supported maximum) MUST be rejected with a clear inline validation error and MUST NOT overwrite the previously saved count.
  - The current configured count MUST be displayed clearly in the Settings row subtitle.

### 2. Dedicated Main Menu Category (Mobile — Modern Categorized Mode)
- **FR-06:** Create a new built-in Main Menu category named **Recent Files** specifically for displaying the home page recent files preview.
- **FR-07:** When the setting is **disabled**, the Recent Files category MUST be completely hidden from the Main Menu (no header, no empty space, no placeholder card).
- **FR-08:** The Recent Files category MUST appear **only in Modern Categorized view mode** on Mobile. In Classic List, Classic Grid, and Custom Canvas view modes, this category is not displayed.
- **FR-09:** When enabled, the Recent Files category MUST appear **immediately below the Storage category by default** and be **expanded by default**.
- **FR-10:** The Recent Files category MUST support the same category behaviors as other built-in Modern Categorized sections:
  - Collapsible / expandable via its category header, with the collapsed/expanded state persisted across sessions.
  - Reorderable relative to other Main Menu categories, with the user's custom category order persisted across sessions.

### 3. Recent Files Content & Item Presentation
- **FR-11:** Populate the category with **up to the user's configured number of recent files (default 5, range 1–200)** from UFM's existing Recent Files data source (recently modified local files across accessible local storage volumes).
- **FR-12:** Each displayed recent file item MUST show:
  - A **preview or thumbnail** when available for that file type (e.g., images, videos, and other thumbnail-capable file types).
  - A **fallback file-type icon** matching the file's type/extension whenever no thumbnail is available or thumbnail loading fails.
  - The **file name**, clearly readable and cleanly ellipsized if it exceeds the available space.
- **FR-13:** Tapping a recent file item MUST perform a **quick tap-to-open action** that opens the file using UFM's standard file-opening behavior (built-in viewers or system/external app chooser as configured by the user).
- **FR-14:** Items MUST be ordered from most recent to oldest, strictly capped at the user's configured maximum count (default 5), and laid out as compact vertical rows matching UFM's Modern Categorized card rows (44dp rounded thumbnail/icon on the left, file name + size/modified metadata in the middle, trailing chevron on the right).
- **FR-14a:** When the category is expanded and displays recent files, include a compact **"View all"** action at the bottom of the category card that opens the full Recent Files screen, while leaving the existing Recent Files tile in the Storage category untouched.
- **FR-14b:** Thumbnail previews MUST respect UFM's global *Show Thumbnails* preference (displaying the file-type fallback icon when global thumbnails are disabled).

### 4. Empty, Loading & Permission States
- **FR-15:** When the feature is enabled and storage access permission has not yet been granted, the Recent Files category MUST remain visible and display a compact, actionable permission prompt so the user can grant access.
- **FR-16:** When the feature is enabled, permissions are granted, and 0 recent files are available, the Recent Files category MUST remain visible and display a compact empty-state message (e.g., *"No recent files yet"*).
- **FR-17:** While recent files are initially loading, the category MUST present a clean, non-jarring loading state without causing abrupt layout jumps across the rest of the Main Menu.

### 5. Freshness & Synchronization
- **FR-18:** The displayed recent files (up to the user's configured count) MUST stay up to date when the user returns to the Main Menu or when recent files are added, modified, renamed, moved, or deleted—filtering out deleted or non-existent files.
- **FR-19:** Tapping a file that was deleted or moved externally just before the tap MUST fail gracefully with a clear user-facing message and refresh the list rather than crashing.

## Non-Functional Requirements
- **NFR-01 (Performance & Smooth Scrolling):** Loading recent files and generating/decoding thumbnails MUST happen asynchronously off the main thread so the Main Menu opens and scrolls smoothly with zero UI jank or ANR risk—even when the user configures a large custom display count (e.g., 25–200 items).
- **NFR-02 (Memory Efficiency):** Thumbnails MUST be appropriately downsampled and cached to avoid excessive memory usage on low-RAM mobile devices, especially when larger display counts are configured.
- **NFR-03 (UI / Theme Consistency):** The category header, file cards/items, thumbnails, fallback icons, count configuration dialog, and empty/permission states MUST conform to UFM's mobile visual design standard and adapt cleanly across Light Mode, Dark Mode, all app themes, and Colorblind Palette settings.
- **NFR-04 (Localization):** All new user-facing labels, settings titles, subtitles, validation errors, empty-state messages, and permission prompts MUST use translatable string resources (no hardcoded English strings).
- **NFR-05 (Settings Backup & Restore):** Both the home-page recent files toggle and the configured display count preference MUST be included in UFM's Settings Backup & Restore flow so user configuration transfers cleanly across devices without breaking compatibility with older backups.
- **NFR-06 (Privacy & Security):** Respect existing file visibility and access-tier boundaries (Full Access vs. Limited Access / SAF); never expose vault-encrypted or inaccessible restricted files in the home page recent files strip.

## Edge Cases & Error States
- **Fewer recent files than configured count:** If fewer recent files exist than the configured count (e.g., 3 files available when configured for 5 or 20), display only the available files cleanly without empty placeholder slots or stretched/distorted cards.
- **Invalid or out-of-range custom count:** Entering empty input, `0`, negative numbers, non-numeric characters, or numbers greater than `200` in the count dialog must show an inline validation error and keep the previous valid value intact. Restoring an out-of-range count from a tampered/future backup must safely clamp into `1..200`.
- **Large custom count (e.g., 50–200):** Rendering and thumbnail loading must remain smooth and memory-safe without blocking the UI thread or causing out-of-memory errors.
- **Long or special-character filenames:** Very long filenames, multi-dot extensions, or Unicode/RTL filenames must truncate cleanly without breaking card alignment or overlapping thumbnails.
- **Unsupported or corrupted media files:** If thumbnail decoding fails for a corrupted image/video or unsupported format, seamlessly fall back to the appropriate file-type icon without crashing or leaving a blank box.
- **File deleted externally before tap:** Show a clear message that the file is no longer available and immediately remove/refresh it from the displayed list.
- **Rapid toggling in Settings or rapid category collapse/expand:** Must not cause duplicate items, race conditions, or stale UI state on the Main Menu.
- **View mode switching:** If the user enables the feature in Modern Categorized mode and switches to Classic List, Classic Grid, or Custom Canvas, the category hides cleanly; switching back to Modern Categorized restores it in its saved position and expanded/collapsed state.
- **No handler app installed:** If the user taps a file type with no built-in viewer and no installed external app capable of opening it, display UFM's standard "no app found" / "open with" error handling gracefully.
- **Existing Main Menu Recent Files tile:** Enabling or disabling the new home page Recent Files category must not break or interfere with the existing Recent Files tile or the full Recent Files screen.

## Out of Scope
- Android TV support (this feature is strictly Mobile-only).
- Displaying this category in Classic List, Classic Grid, or Custom Canvas Main Menu view modes.
- Exceeding UFM's built-in Recent Files history limit (200 files).
- Tracking or displaying remote network/cloud files (SMB, FTP, SFTP, WebDAV, RClone) in the home page recent files list.
- File management actions (delete, rename, share, multi-select, drag-and-drop) directly on the home page recent file items beyond quick tap-to-open.
- Changes to the full Recent Files screen or the underlying Recent Files indexing engine beyond consuming its existing data.

## Success Criteria
- [ ] **Disabled by default & hidden:** On a fresh install or upgrade, the setting is OFF (default count is 5) and the Recent Files category does not appear anywhere on the Main Menu.
- [ ] **Settings toggle & custom count work immediately (Mobile only):** Enabling the toggle in Mobile Settings makes the new Recent Files category appear below Storage (expanded by default) in Modern Categorized mode showing up to 5 items by default; changing the custom count (1–200) updates the displayed item cap immediately upon returning to the Main Menu and rejects invalid/out-of-range values with a clear error; disabling the toggle hides both the count setting and the Main Menu category. None of these controls appear on Android TV.
- [ ] **Thumbnails & fallback icons:** When enabled with recent files present, up to the configured count of most recent local files are displayed, each with a thumbnail preview (or appropriate fallback icon when unavailable) and clearly readable file name.
- [ ] **Quick tap-to-open:** Tapping any displayed recent file opens it directly using UFM's standard file opener; tapping a newly deleted file handles the error gracefully and refreshes the list.
- [ ] **Category behaviors:** The Recent Files category collapses/expands and reorders like other Modern Categorized sections, persisting both state and order across app restarts, and stays hidden in Classic List, Classic Grid, and Custom Canvas modes.
- [ ] **Empty & permission states:** With 0 recent files or missing storage permission, a compact empty-state message or actionable permission prompt is shown inside the category.
- [ ] **Quality, Backup & Localization:** Scrolling and thumbnail loading remain smooth even for large custom counts; both the toggle and custom count preferences are preserved by Settings Backup & Restore; all new strings are translatable; and themes/Light/Dark modes render cleanly.
