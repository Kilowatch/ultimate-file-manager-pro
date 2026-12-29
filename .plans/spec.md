# Specification: Fix Favorite Folder Notification Badge Display, Pinned Shortcut Sync & Background Setup Diagnostics (Issue #109)

## Overview
Resolve GitHub Issue #109, where monitored favorite folders detect new files (causing **Mark as seen** to appear in Manage Favorites) yet fail to display the numeric notification badge on UFM's favorite folder tiles and on pinned Android home screen shortcuts — particularly across all Mobile Main Menu layout modes and on restrictive OEM devices such as Xiaomi / MIUI 14 (Android 13). In addition to ensuring reliable badge detection and display across every UFM home surface and launcher shortcut, provide an immediate **"Check now"** refresh action in Manage Favorites, a **"Refresh Shortcut"** fallback, and an in-app **Badge & Background Setup / Diagnostics** dialog showing live permission/battery readiness, quick links to relevant Android system settings, and OEM/MIUI configuration guidance (including directing users on restrictive launchers to the UFM Favorites Home Screen Widget).

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV (full Android TV D-pad focus, selected/checked state, and unfocused readability compliance, respecting the active Colorblind Palette)
- **Store Flavours:** All flavours (Google Play, Amazon Appstore, FOSS / F-Droid — zero proprietary SDKs or new third-party dependencies)
- **Browser & Home Surface Modes:**
  - All UFM Main Menu layouts on Mobile and Android TV: **Modern Categorized**, **Custom Canvas**, **Classic List**, **Classic Grid**, **Custom Tiles** (both parent tile aggregate badge and inner child favorite tiles), and **Manage Favorites**
  - Home Screen surfaces: **Mobile pinned home screen shortcuts**, **UFM Android Home Screen Favorites Widget**, and **Android TV preview channel posters / custom-launcher pinned shortcuts**
  - Browser auto-clear coverage across **Standalone**, **Tabbed**, and **Twin Window** modes

## User Stories
- As a UFM user monitoring a local or SAF favorite folder (such as a recordings folder), I want the numeric new-file badge to appear reliably on my favorite folder tile in UFM regardless of which Main Menu layout I use (Modern Categorized, Custom Canvas, Classic List, Classic Grid, or inside a Custom Tile), so I can immediately see when new files arrive.
- As a Mobile user who pinned a monitored favorite folder to my Android home screen, I want the pinned shortcut icon to reliably reflect the current unseen file count (and clear back to the normal favorite star when seen), and if my device's OEM launcher (such as MIUI 14) caches or ignores dynamic shortcut icon updates, I want a way to refresh the shortcut and clear guidance pointing me to the UFM Favorites Home Screen Widget.
- As a user troubleshooting why badges or background notifications are not appearing on my device (especially on Xiaomi/MIUI or other battery-restrictive Android 13+ OEMs), I want an in-app **Badge & Background Setup / Diagnostics** screen that checks my current permissions and battery settings, gives one-tap access to the relevant Android settings screens, and explains any required OEM-specific steps.
- As a user testing or verifying a monitored folder, I want a manual **"Check now"** action in Manage Favorites so I can immediately scan monitored folders and verify badge counts without waiting for the 15-minute background polling interval.
- As an Android TV user managing monitored favorite folders, I want all new dialogs, status rows, and refresh controls to be fully navigable by D-pad with UFM's standard yellow focus highlight, clear selected/checked states, and bright readable unfocused controls.

## Functional Requirements

### 1. Reliable Badge Display Across Every UFM Main Menu Layout
- **FR-01 (Universal UFM Tile Badge Coverage):** Whenever a monitored favorite folder has `unseenCount > 0`, its numeric badge (`1`–`99`, `99+`) MUST be visibly rendered on the favorite folder tile across **every** UFM Main Menu presentation:
  - Modern Categorized layout
  - Custom Canvas layout (favorite folder cards on Mobile Custom Canvas)
  - Classic List layout
  - Classic Grid layout
  - Custom Tiles (both individual monitored favorite tiles inside a Custom Tile and the aggregated unseen count on the parent Custom Tile)
  - Manage Favorites list (Mobile and Android TV)
- **FR-02 (Consistent Badge State & Live UI Refresh):** Whenever unseen counts change (via returning to Main Menu, returning to Manage Favorites, tapping **Check now**, tapping **Mark as seen**, opening/exiting a monitored folder, or a background worker update), all visible UFM tile surfaces MUST reflect the updated count without requiring an app restart.
- **FR-03 (Accurate Initial Baseline & Post-Seen Detection):**
  - Enabling **Notify on new files** (on a newly created or edited favorite) MUST reliably establish the folder's baseline without falsely counting pre-existing files, and MUST detect any newly added non-hidden, non-temporary direct-child files on the very next scan.
  - Tapping **Mark as seen** MUST update the baseline to the folder's current files, clear the badge to `0` across all UFM tiles, widgets, shortcuts, and notifications, and accurately detect subsequent new files added afterward (including files written by third-party recording apps such as JemRec).
  - If a monitored folder is reopened or its favorite is edited while `unseenCount > 0`, the badge count MUST stay consistent between Manage Favorites ("Mark as seen" visibility + row badge) and the Main Menu tile — it MUST never be the case that Manage Favorites knows about unseen files while the UFM Main Menu tile shows no badge.

### 2. Reliable Home Screen Pinned Shortcut Badge Synchronization
- **FR-04 (Hardened Pinned Shortcut Updates Across Launchers):**
  - Pinned shortcut badge updates MUST NOT be silently skipped due to overly aggressive or inaccurate shortcut reconciliation on OEM launchers (such as MIUI 14) that fail to report pinned shortcuts consistently.
  - When a monitored favorite's unseen count changes (including from `0` to `>0`, between two positive counts, or back to `0`), UFM MUST attempt to update the pinned shortcut icon with the current count (or restore the normal favorite badge when cleared), while remaining safe and crash-free if the launcher rejects or rate-limits updates.
  - Updating a pinned shortcut icon MUST work both during foreground refreshes (Main Menu resume, Manage Favorites refresh, manual **Check now**, **Mark as seen**, folder open/exit) and during periodic background monitoring runs.
- **FR-05 ("Refresh Shortcut" Fallback Action):**
  - For a pinned mobile favorite (accessible from the Favorite Edit dialog and/or Manage Favorites), provide a **"Refresh Shortcut"** action that immediately re-pushes the shortcut's current icon and badge state (or allows re-pinning if the launcher refuses in-place icon redraws), with clear user feedback explaining the result.
- **FR-06 (Restrictive Launcher / Widget Guidance):**
  - When a user is on a launcher known to cache or ignore dynamic pinned shortcut icon updates (or inside the Badge & Background Setup / Diagnostics dialog and Refresh Shortcut feedback), clearly explain that some OEM launchers (such as Xiaomi MIUI Launcher) do not dynamically redraw pinned shortcut icons, and recommend using the **UFM Favorites Home Screen Widget** as a reliable home-screen badge surface that updates independently of launcher shortcut caching.

### 3. Manual "Check Now" Refresh Action
- **FR-07 (Immediate Manual Scan in Manage Favorites):**
  - Add a visible **"Check now"** (or Refresh) action in Manage Favorites (Mobile and Android TV) when at least one eligible favorite folder has monitoring enabled (or always accessible in the Manage Favorites header/actions when monitoring is configured).
  - Triggering **Check now** MUST immediately scan all monitored favorite folders off the main thread, update stored unseen counts, refresh the Manage Favorites list, refresh the UFM Favorites Widget, update pinned shortcuts / TV preview posters, and show brief feedback (e.g., total unseen files found across monitored folders, or confirmation that all monitored folders are up to date).
  - Concurrent taps while a scan is already running MUST be safely coalesced or ignored so duplicate scans do not race.

### 4. In-App Badge & Background Setup / Diagnostics Dialog
- **FR-08 (Entry Points):**
  - Provide clear, discoverable access to the **Badge & Background Setup / Diagnostics** dialog from **Manage Favorites** (Mobile and Android TV) and from the **Favorite Edit / Monitoring** configuration area when monitoring or background notifications are enabled.
- **FR-09 (Live Device Readiness Checklist):**
  - Display live, accurate status indicators (Ready / Action Needed / Informational) for the settings that affect badge detection and background monitoring on the current device:
    1. **Monitored Folders Summary:** Number of folders with *Notify on new files* enabled and *Background monitoring* enabled, plus current polling interval (15 / 30 / 60 min) and timestamp of the last completed scan (if available).
    2. **Notification Permission (Android 13+):** Whether notifications are granted for UFM and whether the Favorite Folder notification channel is enabled (with a quick action to request permission or open UFM's notification channel settings).
    3. **Battery Optimization / Unrestricted Background Usage:** Whether UFM is exempt from Android battery optimization (with a quick action to open battery optimization / app battery settings).
    4. **Storage / Folder Access Readiness:** Whether all monitored local/SAF folders are currently readable (highlighting any folder with revoked SAF permission or missing storage access).
    5. **Home Screen Shortcut & Widget Readiness:** Status of pinned shortcuts and a concise note recommending the **UFM Favorites Home Screen Widget** if the launcher does not dynamically redraw pinned shortcut badges.
- **FR-10 (OEM / MIUI-Specific Guidance):**
  - Include a dedicated, concise **Device / OEM Tips** section (highlighted automatically on Xiaomi/MIUI/HyperOS devices, and viewable on all devices as expandable/readable guidance) covering:
    - Setting **Battery saver** to **No restrictions** (Unrestricted)
    - Enabling **Autostart / Background autostart** (with a safe best-effort shortcut to OEM settings if available, gracefully falling back to App Info when unavailable)
    - Enabling **Notifications** & **App icon / Notification badges** for UFM and verifying the Favorite Folders notification category is active
    - Allowing **Home screen shortcuts** permission (MIUI-specific) and noting that MIUI Launcher may cache pinned shortcut icons (recommending the UFM Favorites Widget for guaranteed live badges)
- **FR-11 (Background Worker Reliability Under Unrestricted Battery):**
  - Review and harden background monitoring scheduling so that legitimate background checks are not unnecessarily deferred or blocked when the user has enabled background monitoring (e.g., avoiding overly restrictive constraints that prevent checks while battery is low-ish or after device reboot), while strictly preserving **zero idle background work** when no favorite folder has background monitoring enabled.

### 5. Android TV UI, Focus & Accessibility Compliance
- **FR-12 (Android TV 3-State Focus, Selection & Unfocused Readability):**
  - Every new or updated Android TV UI surface (Manage Favorites **Check now** action, **Badge & Background Setup / Diagnostics** dialog, and any updated Favorite Edit controls) MUST strictly adhere to UFM's Android TV visual standard:
    - **Focused State:** Standard yellow focus highlight (respecting the active Colorblind Palette focus fill and leading-edge marker) with high-contrast dark text and icons.
    - **Selected / Checked State (Unfocused):** Clear accent-tinted surface + 2dp bright accent border with crisp white text when selected/checked and unfocused.
    - **Unfocused State:** Visible frosted glass surface/outline with crisp bright white primary text and readable secondary text — never unreadable dark/grey text on dark glass.
  - All scrollable diagnostics dialog containers MUST display vertical fading scrollbars and support smooth D-pad navigation without focus traps.

## Non-Functional Requirements
- **NFR-01 (Zero Idle Background Work):** When no favorite folder has background monitoring enabled, zero periodic background work may be scheduled or running.
- **NFR-02 (Main-Thread Safety):** All folder scanning, shortcut badge updates, diagnostics storage checks, and widget refreshes MUST execute off the main thread with zero UI jank or ANR risk.
- **NFR-03 (Theme, Colorblind & Accessibility Contrast):** All badge pills on every Main Menu layout (including Custom Canvas) MUST maintain clear contrast across Light, Dark, AMOLED, Curated Dark, Material You, and Colorblind Palette themes, and include accurate TalkBack/accessibility plurals.
- **NFR-04 (Localization):** Every new or modified user-facing string MUST be added to English string resources, obsolete translations for any modified existing string key MUST be cleaned from non-English locales, and all new strings MUST be verified across all locales via the project's translation verification workflow.
- **NFR-05 (Zero New Dependencies & FOSS Compliance):** All fixes, diagnostics, and OEM setting intents MUST use standard Android framework / Jetpack APIs with zero new third-party dependencies and full FOSS / F-Droid compatibility.
- **NFR-06 (Safe Intent Fallbacks):** Any quick-open button targeting Android system settings or OEM-specific settings (such as MIUI Autostart or Battery settings) MUST safely check availability and fall back to standard App Details settings without crashing on any device or Android TV build.

## Edge Cases & Error States
- **Custom Canvas with Multiple Favorite Cards or Resized Cards:** Badges on Custom Canvas favorite cards must remain cleanly positioned, unclipped, and legible at all supported card sizes and edit-mode transitions (hidden during canvas edit mode if edit handles occupy the corner, or positioned without colliding with edit controls).
- **MIUI / Restrictive Launcher Returns Empty Pinned Shortcuts List:** Reconciling pinned shortcuts on launchers that restrict or omit pinned shortcut visibility MUST NOT wipe out UFM's knowledge of pinned shortcuts or permanently disable future badge updates.
- **Launcher Rate-Limits or Rejects Shortcut Icon Updates:** Failures must be caught gracefully without crashing, without blocking widget or UFM tile updates, and without losing unseen counts.
- **Background Recording App Writes Temporary File Then Renames (e.g., JemRec):** While a recording is in progress with a temporary extension, it is ignored; once finalized/renamed to its final audio/video filename, the next scan (manual or background) MUST detect it and increment the badge count.
- **User Taps "Mark as Seen" Then New File Arrives:** Tapping **Mark as seen** clears the badge and updates the baseline to current files; any subsequent file added afterward MUST trigger a fresh badge count starting at `1`.
- **SAF Permission Revoked or External Storage Unmounted:** Diagnostics dialog MUST surface the revoked/unreadable folder state clearly instead of silently showing `0` with no explanation.
- **Android 12 and Below (No Runtime `POST_NOTIFICATIONS`):** Diagnostics dialog MUST reflect notification enablement via system notification status rather than falsely showing a missing Android 13+ runtime permission.
- **Android TV (No Mobile Pinned Shortcut Support on Stock Google TV):** Diagnostics dialog and Refresh Shortcut controls MUST adapt cleanly for Android TV (showing TV Preview Channel status and omitting irrelevant mobile-only MIUI/launcher shortcut guidance).
- **Favorite Folder Inside a Custom Tile:** Unseen count MUST appear both on the inner favorite tile and aggregated on the parent Custom Tile across all Main Menu layouts.

## Out of Scope
- Monitoring subfolders recursively (monitoring remains direct-child files of the favorited folder).
- Monitoring network/cloud favorite folders (SMB, SFTP, FTP, WebDAV, Drive, OneDrive, Dropbox, S3, RClone) — remains local and SAF folders only.
- Adding a permanent foreground service with a persistent status-bar notification just to poll favorite folders (polling remains battery-friendly).
- Replacing Android's pinned shortcut API with non-standard or root-only launcher hacks.
- Modifying `SECURITY.md` (not a security policy change).

## Success Criteria
- [ ] A monitored local or SAF favorite folder with newly added files displays its accurate numeric badge (`1`–`99`, `99+`) on **every** UFM Main Menu layout: Modern Categorized, Custom Canvas, Classic List, Classic Grid, Custom Tiles (parent & child), and Manage Favorites.
- [ ] Whenever Manage Favorites displays **Mark as seen** for a favorite folder, that folder's UFM Main Menu tile also displays the matching non-zero badge count.
- [ ] Tapping **Check now** in Manage Favorites immediately scans monitored folders off the main thread, updates badges across Manage Favorites, Main Menu, Widgets, and pinned shortcuts, and reports the scan result to the user.
- [ ] Pinned home screen shortcuts receive dynamic badge updates reliably across foreground and background scans without being broken by OEM shortcut reconciliation, and users can trigger **Refresh Shortcut** if their launcher caches the icon.
- [ ] Opening **Badge & Background Setup / Diagnostics** accurately reports live Notification permission/channel status, Battery optimization status, monitored folder readiness, and last scan status, with working quick-open system settings actions (safe fallbacks on all devices) and clear MIUI/Xiaomi OEM + Favorites Widget guidance.
- [ ] Tapping **Mark as seen** clears the badge across all UFM surfaces, widgets, shortcuts, and notifications, and a subsequent new file added to the folder triggers a new badge count of `1`.
- [ ] Android TV Manage Favorites, **Check now**, and **Badge & Background Setup / Diagnostics** pass full 3-state D-pad compliance (yellow focus highlight + dark text when focused, visible selected/checked state when unfocused, crisp white text on frosted glass when unfocused, respecting Colorblind Palette, with vertical scrollbars and zero focus traps).
- [ ] All new/updated strings pass translation cleanup and verification, unit tests cover the updated badge/reconciliation/diagnostics logic, and Mobile & TV builds succeed cleanly with zero new dependencies.
