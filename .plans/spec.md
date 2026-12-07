# Specification: Protected Data Folder Access & File Opening (Fix EACCES Permission Denied)

## Overview
Users browsing protected data directories (`Android/data`, `Android/obb`, and Root-protected paths such as `/data` and `/data/data`) can currently see folders, files, and item counts, but attempting to open subfolders or files fails with `"Unable to open file EACCES (Permission denied)"`. This specification defines seamless navigation, viewing, external opening, and save-back editing for files inside protected data folders across all authorized access methods — including a new **UFM Built-in Elevated Access** backend (using local Wireless Debugging with Shizuku-style automatic pairing detection and inline notification code entry, requiring no third-party manager app) prioritized 1st in the Elevated Access screen ahead of Porter, Shizuku, and Shevery — as well as SAF and Root, along with clear actionable guidance when required permissions are missing or revoked.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** Standalone, Tabbed, and Twin Window, plus Search, Storage Analyzer, and Categories

## User Stories
- As a user on Android 11–15+, I want to enable **UFM Built-in Elevated Access** via local Wireless Debugging — with automatic pairing-code screen detection and an inline notification input for the 6-digit code — so that I can browse and open `Android/data` and `Android/obb` without installing Porter, Shizuku, or Shevery.
- As a power user with Elevated Access (UFM Built-in, Porter, Shizuku, or Shevery), SAF, or Root enabled, I want to navigate into subfolders inside `Android/data`, `Android/obb`, and `/data` so that I can reach nested app files without hitting `EACCES (Permission denied)`.
- As a user inspecting app data, I want to open files from protected data folders in UFM's built-in viewers (text/code, image, video, audio, PDF, archive, etc.) so that I can view their contents directly.
- As a user working with specialized file types, I want to open files from protected data folders in external apps (both default app and Open With) so that third-party apps can read the file without permission failures.
- As a power user, I want to edit and save text, configuration, or code files inside protected data folders so that my changes are written back to the original location reliably.
- As a user whose Elevated Access, SAF, or Root permission is inactive or revoked, I want a clear, actionable prompt explaining how to grant or re-enable access instead of a raw `EACCES (Permission denied)` error so that I know exactly how to resolve the block.
- As an Android TV user navigating with a D-pad, I want all protected-folder permission prompts, progress indicators, and error dialogs to be fully navigable, clearly focused, and readable in both focused and unfocused states.

## Functional Requirements
- **FR-01 (Protected Subfolder Navigation):** Navigating into any subfolder inside `Android/data`, `Android/obb`, or Root-protected directories (e.g., `/data`, `/data/data`) must succeed whenever an authorized access method (UFM Built-in Elevated Access, Porter, Shizuku, Shevery, SAF, or Root) is active, matching the contents and counts shown in the parent folder without triggering `EACCES`.
- **FR-02 (Built-in Viewers):** Opening any supported file inside a protected data folder must work seamlessly in all built-in viewers (text/code editor, image viewer, video player, audio player, PDF viewer, archive viewer, etc.) across all active access methods (UFM Built-in Elevated Access, Porter, Shizuku, Shevery, SAF, and Root).
- **FR-03 (External App Opening & Open With):** Opening a file from a protected data folder via the default external app or via "Open With" must grant the target app valid read access to the file content without failing with `EACCES (Permission denied)`.
- **FR-04 (Edit & Save-Back):** Editing a file opened from a protected data folder in UFM's built-in editor and saving must write the updated content back to the original file inside the protected directory using the active authorized access method, providing clear confirmation on success or an informative error on failure. In addition, modifications made to a protected file by an external editor (e.g., third-party text/code editors) must automatically sync back to the original protected directory on app resume across Root, UFM Built-in Elevated Access, Porter/Shizuku/Shevery, and SAF.
- **FR-05 (Full Entry-Point Consistency):** Protected folder navigation, file opening, external handoff, and save-back must behave identically across all browser container modes (Standalone, Tabbed, and Twin Window) as well as secondary file entry points (Search results, Storage Analyzer, and Categories).
- **FR-06 (Large-File Feedback & Cancellation):** When preparing a large protected file for viewing, external handoff, or saving takes noticeable time, the app must display clear progress feedback and allow the user to cancel the operation cleanly without freezing the UI.
- **FR-07 (Actionable Permission Guidance):** When opening a protected folder or file fails because Elevated Access (UFM Built-in, Porter, Shizuku, or Shevery), SAF, or Root is unavailable, stopped, or revoked, the app must present a clear, user-friendly explanation and direct action(s) to enable or re-authorize the appropriate access method rather than displaying a raw `EACCES (Permission denied)` error or unformatted error message.
- **FR-08 (Automatic Cleanup):** Any temporary data created to allow built-in viewers, editors, or external apps to read or edit a protected file must be cleaned up automatically once no longer needed so storage is not leaked and protected data does not remain exposed.
- **FR-09 (Android TV UI Compliance):** All dialogs, prompts, buttons, and interactive controls introduced or updated for protected-folder access and Built-in Elevated Access setup (such as permission guidance dialogs, pairing controls, Elevated Access cards, retry/setup buttons, and progress/cancel controls) must adhere to the Android TV Focus & Button Readability Standard:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** Any selectable, checkable, or toggleable TV control must visibly highlight its active selection even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette).
  - **Unfocused State:** Every unfocused TV button and interactive control must remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons — never dark or low-contrast greyish text on a near-transparent dark background.
- **FR-10 (UFM Built-in Elevated Access — Priority & Manager Entry):** Add **UFM Built-in (Wireless ADB)** as the **1st** manager entry in the Elevated Access screen (above Porter, Shizuku, and Shevery). When enabled and connected, UFM Built-in takes top priority for `Android/data` and `Android/obb` operations; users can still enable or switch to Porter, Shizuku, or Shevery at any time.
- **FR-11 (Shizuku-Style Wireless Debugging Pairing — Mobile):** Provide a guided Wireless Debugging pairing flow for UFM Built-in Elevated Access on Mobile (Android 11+):
  - Check and request notification permission where required before starting pairing.
  - Start a background pairing listener that displays a persistent status notification (*"Searching for pairing service…"*), and guide/open Developer Options so the user can tap *"Pair device with pairing code"*.
  - Automatically detect when the local Wireless Debugging pairing service becomes active (code dialog is showing) and update the notification with an inline Direct Reply input field so the user can enter the 6-digit pairing code without leaving Settings.
  - Complete pairing immediately upon code submission, update the notification with success or actionable failure feedback (e.g., wrong code / retry), and stop the pairing listener once paired or cancelled.
- **FR-12 (Local Auto-Connect & Android TV Pairing):** Once paired, UFM Built-in Elevated Access must automatically discover and connect to the local Wireless Debugging service when active, display accurate live status (*Not Paired*, *Searching*, *Wireless Debugging Off*, *Connected*) in Elevated Access, and provide a D-pad-navigable on-screen pairing flow on Android TV (where a mobile Direct Reply notification shade is not available).

## Non-Functional Requirements
- **NFR-01 (Responsiveness):** All privileged read, preparation, and save-back operations must run off the main UI thread with no freezes or ANRs, even for large files or slow storage.
- **NFR-02 (Security & Least Privilege):** Access granted to external apps must be scoped strictly to the individual file being opened, never exposing parent directories or unrelated app data. Temporary copies must be stored privately and removed when no longer needed.
- **NFR-03 (Data Integrity):** Saving edits back to a protected file must not corrupt or truncate the original file if writing fails partway through (e.g., permission revoked mid-save or insufficient space); the user must be notified without silently losing their edits.
- **NFR-04 (Platform & Flavour Parity):** Behavior must be consistent across Mobile and Android TV and across Google Play, Amazon, and FOSS (F-Droid) store flavours, respecting each flavour's supported capabilities.
- **NFR-05 (Accessibility):** All permission prompts, progress dialogs, and error messages must have clear, descriptive labels for screen readers on Mobile and full D-pad focus traversal on Android TV, respecting the active Colorblind Palette.

## Edge Cases & Error States
- **Wireless Debugging disabled or Wi-Fi disconnected:** If UFM Built-in Elevated Access was previously paired but Wireless Debugging is off (e.g., after a device reboot) or Wi-Fi is disconnected, show a clear *"Wireless Debugging Off"* / *"Reconnect"* state with a direct shortcut to Wireless Debugging settings rather than silently failing with `EACCES`.
- **Incorrect or expired pairing code:** Entering a wrong 6-digit pairing code (or submitting after the Settings dialog closed) updates the notification with a clear retry prompt without crashing or leaving the pairing service stuck.
- **Notification permission denied on Android 13+:** If the user denies notification permission during Mobile pairing, explain why the notification is needed for entering the pairing code and offer a direct button to grant it or fall back to manual pairing.
- **Permission revoked mid-session:** Elevated Access (UFM Built-in, Porter, Shizuku, Shevery), SAF, or Root is active when listing the folder, then stops or is revoked before the user taps a file or saves an edit — the app must detect the loss and show actionable re-authorization guidance instead of crashing or showing raw `EACCES`.
- **Android 13/14+ SAF restriction on `Android/data`:** On OS versions where SAF cannot grant access to `Android/data`, permission guidance must direct the user to Elevated Access (Shizuku/Porter/Shevery) or Root rather than looping on a blocked SAF picker.
- **Low storage space:** Opening or saving a large protected file when device free space is insufficient must fail gracefully with a clear "insufficient storage" message and clean up any partial data.
- **Special file names & deep paths:** File and folder names containing spaces, Unicode characters, quotes, shell metacharacters, or deeply nested paths must open and save reliably without path parsing errors.
- **Read-only files or restricted ownership:** Opening a read-only protected file succeeds for viewing; attempting to save edits fails gracefully with a clear error while keeping the user's edits intact in the editor so they can copy or save elsewhere.
- **Symlinks & broken symlinks:** Navigating or opening valid symlinks inside `/data` or `Android/data` resolves cleanly; broken symlinks or inaccessible targets show a clear, specific error.
- **Zero-byte, extensionless, or unknown-type files:** Opening empty or extensionless files does not crash and offers appropriate viewer / Open With options.
- **No external app installed:** When no external app can handle a protected file's type, the app shows the standard "no app found" feedback rather than a permission denied error.
- **File removed or locked by owning app:** If the target file disappears or is locked between listing and opening, the app shows a clear error and refreshes or lets the user retry cleanly.
- **Twin Window concurrency:** Opening a protected file from one pane in Twin Window mode must not disrupt browsing or selection state in the other pane.
- **Error message formatting:** User-facing error messages must never display raw format placeholders (such as `%1$s`) or uncontextualized OS error codes alone.

## Out of Scope
- Bypassing Android OS storage restrictions without user-authorized Elevated Access (Shizuku/Porter/Shevery), SAF, or Root.
- Adding support for new third-party elevated service providers beyond existing supported managers (Shizuku, Porter, Shevery, SAF, and Root).
- Redesigning the main file browser layout or item-count display beyond the navigation, file-opening, progress, and permission-guidance flows.

## Success Criteria
- [ ] **UFM Built-in (Wireless ADB)** appears 1st in the Elevated Access screen (above Porter, Shizuku, and Shevery) and takes priority when enabled and connected.
- [ ] On Mobile (Android 11+), starting UFM Built-in pairing detects when the Wireless Debugging pairing code dialog is open, updates the notification with an inline Direct Reply field for the 6-digit code, pairs successfully without leaving Settings, and auto-connects to local Wireless Debugging.
- [ ] On Android TV, UFM Built-in pairing is fully D-pad navigable and auto-connects once paired.
- [ ] Navigating into subfolders inside `Android/data`, `Android/obb`, and `/data` succeeds with zero `EACCES` errors when Elevated Access (UFM Built-in, Porter, Shizuku, Shevery), SAF, or Root is active.
- [ ] Files inside protected data folders open cleanly in all built-in viewers (text/code, image, video, audio, PDF, archive) across Standalone, Tabbed, Twin Window, Search, Storage Analyzer, and Categories.
- [ ] Files inside protected data folders open cleanly in external apps (both default app and Open With) without `EACCES` or permission errors.
- [ ] Editing a file from a protected data folder in the built-in editor and saving—or modifying it in an external editor and returning to UFM—writes the changes back to the original protected path and persists across reloads, without corrupting the file on write failure.
- [ ] When Elevated Access, SAF, or Root is inactive or revoked, attempting to open a protected folder or file shows clear, actionable guidance instead of raw `EACCES (Permission denied)` or unformatted placeholders.
- [ ] Large protected files show responsive progress feedback with working cancellation, and temporary data is cleaned up automatically after use.
- [ ] All new or updated Android TV dialogs and prompts meet the Android TV Focus & Button Readability Standard across Focused, Selected/Checked (unfocused), and Unfocused states, including with Colorblind Palette enabled.
- [ ] Verified on both Mobile and Android TV across all store flavours (Google Play, Amazon, FOSS / F-Droid).
