# Specification: System-Wide HTTP/HTTPS Download Interception

## Overview
Enable Ultimate File Manager Pro's Download Manager to intercept downloadable HTTP/HTTPS file links and shared URLs from browsers and external apps—even when UFM is completely closed—so users can hand off downloads directly to UFM's Download Manager with full control over destination folder, pause/resume, and storage checks. The feature is controlled by an opt-in enable/disable option inside the Download Manager (disabled by default) and displays a `UFMStandard`-compliant explanatory confirmation popup every time the user turns it on.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to Download Manager and system-wide link/share handling)

## User Stories
- As a user browsing the web or using another app while UFM is closed, I want tapping a downloadable HTTP/HTTPS file link (such as a `.zip`, `.apk`, `.pdf`, `.mp4`, or `.iso`) to offer UFM's Download Manager so I can download it directly into my chosen folder with pause/resume support.
- As a user encountering a download link without a recognizable file extension (or inside a browser that handles downloads internally), I want to use the system "Share" menu to send the HTTP/HTTPS link to UFM even when UFM is closed so I can still download it with UFM.
- As a privacy- and clutter-conscious user, I want HTTP download interception to be disabled by default so UFM never appears in system link or share choosers unless I explicitly opt in.
- As a Download Manager user, I want an easy-to-find toggle inside the Download Manager to enable or disable HTTP download interception at any time without restarting the app.
- As a user enabling download interception, I want a clear confirmation popup explaining what enabling the feature will do—with the ability to confirm or cancel—so I understand how UFM will interact with external links before turning it on.
- As a user intercepting a download link, I want UFM to open the Download Manager with a pre-filled download confirmation dialog so I can inspect or edit the URL, verify the filename, and choose or confirm the save folder before the transfer begins.
- As an Android TV user, I want the Download Manager toggle, confirmation popup, and pre-filled download dialog to follow `UFMStandard` with full D-pad remote navigation.
- As a user migrating between devices, I want my download interception preference to be included in Settings Backup & Restore so my configuration carries over seamlessly.

## Functional Requirements
- **FR-01 — Disabled by Default:** HTTP/HTTPS download interception must be disabled by default on fresh installs and for users upgrading from previous versions. While disabled, UFM must not appear in system link choosers for HTTP/HTTPS file downloads or as a download URL target in the system Share menu.
- **FR-02 — Download Manager Toggle Control:** Add an enable/disable option inside the Download Manager screen on both Mobile and Android TV that clearly displays the current interception state (enabled/disabled) and allows the user to toggle it at any time.
- **FR-03 — Explanatory Confirmation Popup on Enable:** Every time the user attempts to switch HTTP download interception from disabled to enabled, display a `UFMStandard`-compliant glass confirmation dialog explaining clearly what enabling the feature will do:
  - UFM will appear as a download handler when tapping downloadable HTTP/HTTPS file links in browsers and other apps, even when UFM is closed.
  - UFM will also appear in the system Share menu so users can share any HTTP/HTTPS link directly to the Download Manager (useful for links without file extensions or browsers that handle downloads internally).
  - Intercepted links will open the Download Manager's pre-filled confirmation dialog before starting any download.
- **FR-04 — Enable / Cancel Confirmation Behavior:** The explanatory popup must present stacked primary ("Enable") and secondary ("Cancel") actions following `UFMStandard`. Choosing "Enable" activates interception and saves the preference as enabled. Choosing "Cancel" or dismissing the dialog (via Back button or tapping outside) must keep interception disabled and ensure the toggle remains in the off state.
- **FR-05 — Immediate Disable:** Switching HTTP download interception from enabled to disabled must take effect immediately without requiring an app restart, removing UFM from system HTTP/HTTPS download link and share choosers.
- **FR-06 — Closed-App (Cold-Start) Interception & Smart Link Router (1DM-Style):** When enabled and set as the system Default Browser via Android's Default Browser prompt, tapping *any* HTTP/HTTPS link in WhatsApp, browsers, or external apps must be intercepted even when UFM is completely closed:
  - Downloadable links (matching downloadable file extensions, downloadable MIME types, or download query hints) open UFM's Download Manager with the pre-filled Direct Download confirmation dialog.
  - Normal web pages are transparently forwarded straight to the user's chosen Fallback Browser (e.g., Samsung Internet, Chrome, Firefox) with zero visible UI flash and strict loop protection.
  - Disabling the toggle immediately disables the browser alias so Android reverts to the user's normal browser without requiring an app restart.
- **FR-07 — Supported Downloadable Link Types:** When enabled, UFM must intercept common downloadable HTTP/HTTPS file links—including archives (e.g., `.zip`, `.rar`, `.7z`, `.tar`, `.gz`, `.bz2`, `.xz`), installers/packages (e.g., `.apk`, `.apks`, `.xapk`, `.exe`, `.msi`, `.dmg`, `.deb`, `.rpm`), documents (e.g., `.pdf`, `.doc`, `.docx`, `.xls`, `.xlsx`, `.ppt`, `.pptx`, `.epub`, `.csv`), media files (e.g., `.mp4`, `.mkv`, `.avi`, `.mov`, `.webm`, `.mp3`, `.flac`, `.wav`, `.ogg`, `.m4a`), and disk/binary images (e.g., `.iso`, `.img`, `.bin`)—without intercepting ordinary web pages (standard HTML browsing links).
- **FR-08 — "Share to UFM" URL Hand-Off:** When enabled, UFM must appear in the Android system Share menu for text/URL shares so users can share any HTTP/HTTPS URL (including direct URLs without file extensions or text snippets containing an HTTP/HTTPS URL) from any app into the Download Manager.
- **FR-09 — Pre-Filled Download Confirmation Dialog:** Upon receiving an intercepted HTTP/HTTPS link or shared URL, UFM must open the Download Manager and present the Direct Download confirmation dialog pre-filled with the intercepted URL, allowing the user to review/edit the URL, see the destination folder (or change it), and either start the download or cancel.
- **FR-10 — Legal Gate, Network Policy & Preflight Compliance:** If the user has not yet accepted the Download Manager's mandatory first-use Legal & Non-Piracy Gate, the Legal Gate must be shown first; upon acceptance, the intercepted URL must be preserved and immediately populate the pre-filled Direct Download dialog. Existing network policy rules (Wi-Fi only vs. all networks) and storage preflight checks (writable directory, free space, FAT32 4 GB limit) must continue to apply to all intercepted downloads.
- **FR-11 — State Persistence Across Restarts & Reboots:** The enabled/disabled interception preference must persist across app restarts and device reboots, with the system registration state always staying synchronized with the saved user preference.
- **FR-12 — Settings Backup & Restore:** The HTTP download interception setting must be included in Settings Backup & Restore, remaining backwards-compatible with older backups (defaulting to disabled when missing) and synchronizing the system interception registration when a backup is restored.
- **FR-13 — Localization:** All new user-facing strings (toggle label, subtitle/status, confirmation dialog title, explanation text, buttons, and validation/error messages) must be translatable and synced across all supported app languages.

## Non-Functional Requirements
- **NFR-01 — `UFMStandard` UI/UX Compliance:** The Download Manager toggle control and the explanatory confirmation popup must strictly follow `UFMStandard` across both Mobile (frosted glass dialog background, transparent dialog window, embedded stacked Material 3 primary/secondary buttons, theme & AMOLED support) and Android TV (650dp glass dialog width, D-pad focusable TV buttons, TV safe margins, clear focus highlights).
- **NFR-02 — Zero Background Overhead When Closed:** Intercepting downloads while UFM is closed must not rely on a persistent background service, wake lock, or clipboard polling; it must consume zero battery and memory when UFM is not running.
- **NFR-03 — Security & Input Validation:** All intercepted URLs and shared text from external apps must be treated as untrusted input. Only valid `http://` and `https://` URLs may be accepted into the pre-filled download dialog; non-HTTP schemes (e.g., `file://`, `content://`, `javascript://`), malformed URLs, and abnormally large text payloads must be rejected gracefully with user-friendly feedback.
- **NFR-04 — Accessibility & Remote Navigation:** Every new control and dialog button must have clear labels, content descriptions, and predictable keyboard/D-pad focus order on Android TV.
- **NFR-05 — Store Policy Compliance:** The feature must remain strictly opt-in, transparent in its user-facing explanation, and compliant with Google Play, Amazon Appstore, and F-Droid guidelines.

## Edge Cases & Error States
- **Shared text containing extra words around a URL:** When an external app shares text such as `"Download here: https://example.com/file.zip"`, UFM should extract the first valid HTTP/HTTPS URL and pre-fill the dialog. If the shared text contains no valid HTTP/HTTPS URL, UFM must display a clear error message and avoid opening an invalid download dialog.
- **Warm launch vs. cold launch:** Intercepting a link while UFM (or the Download Manager) is already open must populate the pre-filled download dialog cleanly without duplicating activities or stacking duplicate dialogs.
- **Dismissing the explanatory popup:** Tapping Cancel, pressing Back, or tapping outside the confirmation popup when toggling interception on must leave the setting disabled and return the toggle visually to the off state.
- **Cancelling the pre-filled download dialog:** Dismissing or cancelling the pre-filled download dialog must not start any transfer or create empty/partial files on disk.
- **Declining the Legal Gate on an intercepted link:** If a first-time user intercepts a link and declines the mandatory Legal Gate, the intercepted download must be cancelled and the Download Manager must close cleanly.
- **Storage & network constraint failures:** If the destination folder is unwritable, lacks sufficient space, hits the FAT32 4 GB file size limit, or violates the Wi-Fi-only policy, the existing Download Manager validation and dialogs must handle it gracefully.
- **Browsers with internal download managers:** Some mobile browsers handle HTTP downloads internally without querying Android's system chooser; users can still invoke "Share" on the link to send it to UFM, and the explanatory popup should note this so expectations are clear.
- **Restoring a backup with interception enabled:** Importing a settings backup where HTTP download interception was enabled must both restore the saved preference and activate system interception registration on the target device.
- **Android TV environments:** On Android TV devices with limited browsers or share menus, the toggle and explanatory popup must still render cleanly, remain fully D-pad navigable, and intercept links from TV browsers or external apps whenever enabled.

## Out of Scope
- Automatically starting intercepted downloads silently in the background without showing the pre-filled confirmation dialog.
- Intercepting browser-internal downloads that the browser never exposes to Android (e.g., via Accessibility Services, local VPN/proxy interception, or browser extensions).
- Background clipboard monitoring while UFM is closed.
- Intercepting non-HTTP/HTTPS protocols (such as FTP, SFTP, or magnet/torrent links, which are handled separately).
- Per-extension or per-domain allowlists, blocklists, or custom MIME-type rules.
- Importing third-party browser cookies or authenticated web sessions for intercepted links.

## Success Criteria
- [ ] HTTP/HTTPS download interception is disabled by default on fresh installs and upgrades; while disabled, UFM does not appear in system HTTP download link or share choosers.
- [ ] Download Manager displays a `UFMStandard`-compliant toggle for HTTP download interception on both Mobile and Android TV.
- [ ] Switching the toggle from off to on always displays a `UFMStandard`-compliant glass confirmation popup explaining what the feature does, with stacked Enable / Cancel buttons.
- [ ] Selecting Cancel or dismissing the popup leaves interception disabled and keeps the toggle off; selecting Enable activates interception and persists the state.
- [ ] Switching the toggle off immediately disables system interception without requiring an app restart.
- [ ] When enabled and UFM is completely closed, tapping a downloadable HTTP/HTTPS file link (e.g., `.zip`, `.apk`, `.pdf`, `.mp4`, `.iso`) offers UFM and opens Download Manager with the Direct Download dialog pre-filled with that URL.
- [ ] When enabled and UFM is completely closed, sharing an HTTP/HTTPS URL (or text containing one) via the Android Share menu opens Download Manager with the Direct Download dialog pre-filled with the extracted URL.
- [ ] Ordinary web page links (HTML pages without downloadable file extensions) are not hijacked by UFM.
- [ ] Invalid, non-HTTP/HTTPS, or URL-less shared text is rejected gracefully with clear user feedback.
- [ ] First-use Legal Gate, network policy, and storage preflight checks all work seamlessly with intercepted links.
- [ ] Zero background services or battery overhead are used while UFM is closed.
- [ ] Settings Backup & Restore exports and imports the interception preference cleanly and keeps system registration synchronized on restore.
- [ ] All new strings are localized across all supported languages, and both Mobile and Android TV layouts adhere strictly to `UFMStandard`.
