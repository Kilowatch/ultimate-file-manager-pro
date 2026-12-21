# Specification: Separate Favorite Folder Navigation from Last Opened Location

**Reference:** [GitHub Issue #93](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/93)

## Overview
Users who rely on **Last Opened Location** for normal app startup want external Favorite folder shortcuts to open their saved folder paths directly without overwriting or disrupting their saved session location. This specification defines an always-on separation between external Favorite shortcut sessions and normal app navigation so both workflows operate independently.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** Standalone browser sessions (Local/SAF and Network/Cloud) launched from external Favorite shortcuts; Tabbed and Twin Window modes are unaffected unless a user explicitly navigates into them during normal app use.

## User Stories
- As a power user with **Last Opened Location** enabled as my startup screen, I want tapping a pinned Favorite folder shortcut on my Mobile home screen to open that exact folder without overwriting the location UFM remembers for normal app launches.
- As an Android TV user, I want selecting a Favorite folder card from the Android TV home channel to open that saved folder directly without changing my saved **Last Opened Location**.
- As a user browsing inside a Favorite-launched session, I want navigating into subfolders or parent folders within that same session to stay isolated so my normal session-resume location remains intact.
- As a user returning to UFM through the normal app launcher icon, I want to resume right where I left off from my last normal browsing session (or return to the app's configured start screen if **Last Opened Location** is not selected).
- As a user tapping a Favorite tile inside the app (e.g., from the main menu or Manage Favorites), I want it to behave as normal in-app navigation and update **Last Opened Location** as usual.

## Functional Requirements
- **FR-01 — Direct Shortcut Navigation:** Every external Favorite shortcut (Mobile home screen pinned shortcut or Android TV home channel card) must always open its own saved target folder path directly, regardless of the user's **Last Opened Location** or configured default start screen.
- **FR-02 — Session-Level Isolation from Last Opened Location:** Launching a Favorite via an external shortcut must not record, overwrite, or clear the persisted **Last Opened Location** when the browser opens or resumes.
- **FR-03 — Subfolder & Parent Navigation Isolation:** While the user remains inside the browser session launched by an external Favorite shortcut, navigating to subfolders, parent directories, or other paths within that same browser session must continue to be excluded from updating **Last Opened Location**.
- **FR-04 — Normal App Navigation Unchanged:** Opening UFM normally via the app launcher (or navigating to folders from inside the app, including in-app Favorite tiles and Manage Favorites) must continue to read and update **Last Opened Location** exactly as before.
- **FR-05 — Always-On Behavior:** This separation must be active automatically with no new Settings toggle or user configuration required.
- **FR-06 — Coverage Across Storage Types:** Isolation must apply equally to external Favorite shortcuts targeting local storage, removable storage (SD card / USB), SAF-backed folders, root paths, network shares (SMB/FTP/SFTP/WebDAV/NFS), cloud/online storages, and paired devices.
- **FR-07 — Reopening After Backgrounding:** If a user backgrounds a Favorite-launched browser session and later resumes it from Recents or the shortcut, it must still remain isolated from **Last Opened Location**. If the user later launches UFM normally from the launcher icon, the previously saved normal **Last Opened Location** must still be intact.
- **FR-08 — Returning to Main App Context:** If the user explicitly exits the isolated Favorite session to the main storage/home screen or opens a separate normal browsing screen within the app, normal **Last Opened Location** tracking resumes from that point onward.

## Non-Functional Requirements
- **NFR-01 — Zero Startup Latency Regression:** Resolving whether a session is Favorite-isolated must add no perceptible delay to launching a Favorite shortcut or starting UFM normally.
- **NFR-02 — No Persistence Side Effects:** No additional persistent user settings, backup keys, or preference migrations are required.
- **NFR-03 — App Security Compatibility:** If app lock / security unlock is enabled, the unlock gate must still protect Favorite shortcut launches without causing the post-unlock destination to be mistakenly recorded as **Last Opened Location**.
- **NFR-04 — No UI or Translation Changes:** This change introduces no new UI controls, dialogs, or user-facing strings on Mobile or Android TV. Existing Android TV D-pad focus, selected/checked, and unfocused readability standards remain unaffected.

## Edge Cases & Error States
- **Target Favorite folder no longer exists or storage is unmounted:** Opening the broken Favorite shortcut shows the existing shortcut error/fallback flow and must **not** overwrite the user's saved **Last Opened Location** with an error screen or fallback location.
- **Revoked permissions or unreachable network/cloud share:** Same as above — failure to open the Favorite shortcut must leave **Last Opened Location** untouched.
- **Opening a file viewer from inside a Favorite-launched session:** Viewing an image, video, audio file, or document from the isolated session and returning to the Favorite browser must keep the browser session isolated and must **not** update **Last Opened Location**.
- **Launching a second Favorite shortcut while another Favorite session is open:** The second shortcut opens its own saved folder path directly and remains isolated from **Last Opened Location**.
- **Launching a Favorite shortcut on Android TV when Last Opened Location is configured vs. not configured:** Always opens the Favorite folder directly and never mutates **Last Opened Location**.
- **Process death / OS recreation of an isolated Favorite browser session:** If Android recreates the Favorite-launched browser screen after process death (e.g., from Recents), it must preserve its isolated status and not overwrite **Last Opened Location** upon restoration.
- **Cold start via app launcher while a Favorite session was the most recent app activity:** Opening UFM from the launcher icon must still honor the last *normal* saved location, not the Favorite shortcut's folder.
- **In-app Favorites:** Opening a Favorite from inside the app (main menu Favorite tile or Manage Favorites) is intentionally treated as normal in-app navigation and **does** update **Last Opened Location**.

## Out of Scope
- Adding a Settings toggle to enable/disable Favorite vs. Last Opened Location separation.
- Changing how in-app Favorite tiles or Manage Favorites interact with **Last Opened Location**.
- Changing how **Last Opened Location** itself works for non-Favorite sessions (Tabbed, Twin Window, generic feature screens, storage availability fallbacks).
- Changing Favorite shortcut creation, icon rendering, Android TV preview channel management, or shortcut error dialog design.
- Adding a separate "Last Favorite Location" memory feature.

## Success Criteria
- [ ] With **Last Opened Location** set as the start screen and a normal folder (e.g., `Folder A`) saved as the last location, launching a Mobile home screen Favorite shortcut for `Folder B` opens `Folder B` directly.
- [ ] Navigating into `Folder B/Subfolder` within that Favorite session and then launching UFM normally from the app launcher icon still opens `Folder A`, not `Folder B` or `Folder B/Subfolder`.
- [ ] Selecting a Favorite folder card from the Android TV home channel opens that folder directly without overwriting the saved **Last Opened Location**.
- [ ] Isolation holds for both local/SAF/removable storage Favorites and network/cloud/paired-device Favorites.
- [ ] Viewing a file from inside a Favorite-launched session and returning to the folder keeps **Last Opened Location** unchanged.
- [ ] Launching a Favorite shortcut whose target folder is missing, unmounted, or unreachable does not overwrite **Last Opened Location**.
- [ ] After Android recreates an isolated Favorite session (e.g., after background process kill), resuming it does not overwrite **Last Opened Location**.
- [ ] Opening a Favorite from inside UFM (main menu tile or Manage Favorites) continues to update **Last Opened Location** normally.
- [ ] No new Settings toggles, backup keys, or UI changes are introduced on Mobile or Android TV.
