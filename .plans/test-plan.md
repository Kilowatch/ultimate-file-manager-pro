# Test Plan: Protected Data Folder Access, File Opening & UFM Built-in Elevated Access

## Scope
End-to-end verification of:
- **UFM Built-in Elevated Access** (local Wireless Debugging, placed 1st with *Recommended* badge on Android 11+, Shizuku-style Direct Reply notification pairing on Mobile, D-pad pairing on Android TV, lazy on-demand connection, Forget/Re-pair, and Settings Backup).
- **Protected Data Folder Access & File Opening** (`Android/data`, `Android/obb`, and Root-protected `/data`) across Standalone, Tabbed, Twin Window, Search, Storage Analyzer, and Categories — covering subfolder navigation, built-in viewers, external apps / Open With, built-in editor atomic save-back + failure recovery, external-editor auto-sync on resume, cancellable large-file progress, automatic cleanup, and actionable permission guidance.

**Out of scope:** Bypassing Android restrictions without authorized Elevated Access / SAF / Root; adding new third-party elevated managers.

## Build to Test
- Build each variant **one at a time** (never combined in one Gradle command):
  - `./gradlew assembleMobileGoogleDebug`
  - `./gradlew assembleMobileFossDebug`
  - `./gradlew assembleTvGoogleDebug`
  - `./gradlew assembleTvFossDebug`
- Install the matching debug APK on your target device/emulator before starting.

## Test Environment
- [ ] Physical Android 11–15+ phone (Mobile layout + Wireless Debugging + optional Root)
- [ ] Android TV device or emulator (TV layout + D-pad navigation)
- [ ] Android 10 (API 29) emulator or device (verifies API < 30 card hiding)
- [ ] Android 14/15 (API 34/35) device (verifies Android 14+ SAF-loop guard & FGS rules)

---

## 1. Happy Path Tests

### TC-001: Mobile UFM Built-in Wireless Debugging Pairing (Shizuku-Style Direct Reply)
**Covers:** FR-10, FR-11, FR-12, Q7, Q8, Q9, Q13
**Preconditions:** Android 11+ phone connected to Wi-Fi; Developer Options enabled; UFM Built-in not yet paired; Porter/Shizuku not required.
**Steps:**
1. Open UFM and navigate to **Elevated Access** from the main screen.
2. Verify **UFM Built-in (Wireless ADB)** is listed **1st** with the **Recommended** badge (and Porter does not have the Recommended badge).
3. Tap **Pair Wireless Debugging**.
4. If prompted on Android 13+, grant notification permission.
5. Confirm UFM displays a persistent notification *"Searching for pairing service…"* and opens **Developer Options**.
6. Tap **Wireless debugging**, enable it, and tap **Pair device with pairing code**.
7. Wait 1–2 seconds without leaving Settings and pull down the notification shade.
8. Confirm the notification updated automatically to **"Pairing service found"** with an **Enter Pairing Code** button.
9. Tap **Enter Pairing Code**, type the 6-digit code shown on screen, and tap Send.
10. Return to UFM's **Elevated Access** screen.
**Expected Result:** Notification updates to *"UFM Built-in Elevated Access Ready"*, foreground pairing notification disappears (no permanent status-bar notification remains), and the **UFM Built-in** card shows **Connected (Local Wireless ADB)** with the hero panel active.
**Pass Criteria:** Pairing completes without leaving Settings and UFM Built-in transitions to Connected.

### TC-002: Protected Subfolder Navigation (`Android/data`, `Android/obb`, `/data`)
**Covers:** FR-01
**Preconditions:** UFM Built-in (or Porter/Shizuku) connected; optional Root enabled for `/data`.
**Steps:**
1. Open Internal Storage in Standalone File Browser and navigate to `Android/data`.
2. Tap any app package folder (e.g., `com.android.chrome` or a game folder) and drill into nested subfolders (`files/`, `cache/`).
3. Use hardware keyboard or D-pad arrow keys + Enter to open a nested subfolder.
4. Open **More → Go to Path** and enter `/storage/emulated/0/Android/data/<package>/files`.
5. If rooted, open Root Storage and navigate into `/data/local/tmp` and `/data/data/<package>`.
**Expected Result:** Every subfolder opens cleanly with accurate contents and item counts; zero `EACCES (Permission denied)` errors.
**Pass Criteria:** All tap, keyboard/D-pad, and Go-To-Path subfolder navigations succeed without error.

### TC-003: Opening Protected Files in Built-In Viewers Across All 6 Entry Points
**Covers:** FR-02, FR-05
**Preconditions:** UFM Built-in or Shizuku/Root active; sample text/JSON, image, PDF, audio/video, and ZIP files present in `Android/data/<pkg>/files/`.
**Steps:**
1. In **Standalone** File Browser, tap each sample file (text/JSON, image, PDF, video/audio, ZIP) and confirm it opens in its built-in viewer with the original filename in the header.
2. Repeat opening a protected file in **Tabbed Mode** (`FileBrowserFragment`).
3. Repeat opening a protected file in **Twin Window Mode** (`FileBrowserFragment` in one pane while the other pane browses Downloads).
4. Open **Search**, find a file inside `Android/data`, and tap it.
5. Open **Storage Analyzer**, locate a large file inside `Android/data` or `Android/obb`, and tap it.
6. Open **Categories** (or pin a protected file as a **Favorite** on the Main Menu) and tap it.
**Expected Result:** Every built-in viewer renders the file content cleanly with zero `EACCES` errors; Twin Window's second pane remains undisturbed.
**Pass Criteria:** All 6 entry points open protected files in built-in viewers without permission errors.

### TC-004: Opening Protected Files in External Apps & "Open With"
**Covers:** FR-03
**Preconditions:** At least one third-party viewer/editor (e.g., QuickEdit, VLC, Gallery) installed; UFM Built-in or Shizuku active.
**Steps:**
1. Navigate to `Android/data/<pkg>/files/` and tap a file that offers the "Open With" choice dialog (or long-press → **Open With**).
2. Choose an external app (e.g., QuickEdit or a third-party PDF/image viewer).
3. Confirm the external app loads and displays the file contents with the original filename.
**Expected Result:** External app opens the file smoothly without `EACCES` or blank/0-byte content.
**Pass Criteria:** External app displays the full protected file content.

### TC-005: Built-In Editor Save-Back in `TextViewerActivity`
**Covers:** FR-04
**Preconditions:** A writable text/JSON config file inside `Android/data/<pkg>/files/` (and/or `/data/local/tmp/` on rooted device).
**Steps:**
1. Tap the text/JSON file to open it in UFM's built-in Text Viewer.
2. Tap **Edit**, add a comment or line, and tap **Save**.
3. Confirm the *"File saved"* toast appears and the editor exits edit mode.
4. Press Back to close the viewer, then re-open the exact same file.
**Expected Result:** The newly added line is present and persisted in the original protected directory.
**Pass Criteria:** Edit persists after closing and re-opening the file.

### TC-006: External-Editor Auto-Sync on App Resume
**Covers:** FR-04, Q3
**Preconditions:** External text editor (e.g., QuickEdit) installed; UFM Built-in, Shizuku, or Root active.
**Steps:**
1. Open a text file inside `Android/data/<pkg>/files/` via **Open With** in the external text editor.
2. Edit the file in the external editor and save it.
3. Switch back to UFM (bringing the browser back to foreground).
4. Re-open the file in UFM's built-in viewer.
**Expected Result:** On resume, UFM syncs the external edit back to the original protected path and shows *"Protected file changes saved back"*; re-opening displays the external edit.
**Pass Criteria:** External editor changes persist in the original protected file after returning to UFM.

### TC-007: Porter / Shizuku / Shevery Fallback When UFM Built-in Is Disabled
**Covers:** FR-01, FR-02, FR-10
**Preconditions:** Both UFM Built-in and Porter (or Shizuku) are connected.
**Steps:**
1. Open **Elevated Access** and toggle **Allow App Access** OFF on the **UFM Built-in** card (confirming disconnect).
2. Confirm the hero panel switches to **Porter** (or **Shizuku**) as active backend.
3. Browse `Android/data/<pkg>/files/`, open a file in a built-in viewer, edit & save it.
**Expected Result:** UFM seamlessly falls back to Porter/Shizuku (via the UID-2000 bridge) for both reading and writing without `EACCES`.
**Pass Criteria:** File opens and saves cleanly via Porter/Shizuku while UFM Built-in is disabled.

---

## 2. Edge Cases

### TC-008: Large Protected File (>5 MB) Progress Dialog & Cancellation
**Covers:** FR-06, Q1
**Preconditions:** A file larger than 5 MB (e.g., a 50+ MB `.obb`, video, or `.zip`) inside `Android/data` or `Android/obb`.
**Steps:**
1. Tap the >5 MB file.
2. Confirm the `UFMStandard` glass progress dialog (*"Preparing Protected File…"*) appears immediately with filename, progress bar, byte readout, and **Cancel** button.
3. Tap **Cancel** mid-transfer.
4. Tap the same file again and let it finish preparing.
**Expected Result:** Cancelling aborts immediately, shows *"File open cancelled"*, leaves no corrupted viewer launch; letting it finish opens the file cleanly.
**Pass Criteria:** Progress updates smoothly, Cancel aborts cleanly, and subsequent open succeeds.

### TC-009: Automatic Staged File Cleanup & Cache Protection
**Covers:** FR-08, Q2
**Preconditions:** UFM Built-in active.
**Steps:**
1. Open a protected file in UFM's built-in Image or Text Viewer, then press Back to close the viewer.
2. Verify via ADB/inspector that `cacheDir/protected_staging/<hash>/` for that built-in viewer file was deleted immediately.
3. Open a protected file in an external editor, edit it, do NOT return immediately, force-stop and relaunch UFM (simulating >1h startup cache purge), then resume the browser.
**Expected Result:** `UfmApplication.purgeOldCacheFiles()` does not wipe `protected_staging` or `root_staging`; unmodified external staged files are evicted after 24h TTL or >250 MB LRU cap.
**Pass Criteria:** Built-in viewer temp files are deleted on close; unsynced external edits survive startup purge.

### TC-010: Special Filenames, Spaces, Quotes, Symlinks & Extensionless Files
**Covers:** Edge Cases (special names, symlinks, zero-byte/extensionless)
**Preconditions:** Files in `Android/data/<pkg>/files/` named `my 'quoted' file (1).txt`, `empty.txt` (0 bytes), `README` (no extension), and a directory symlink (if present).
**Steps:**
1. Navigate to the folder and verify the directory symlink appears as a folder and opens cleanly.
2. Open `my 'quoted' file (1).txt` in Text Viewer, edit and save it.
3. Open `empty.txt` (0 bytes) and `README` (extensionless).
**Expected Result:** No shell escaping errors, no crashes, and quoted filename saves back cleanly.
**Pass Criteria:** All special-name and edge-case files open without error.

### TC-011: Android 10 (API 29) — UFM Built-in Card Hidden
**Covers:** Q10
**Preconditions:** Android 10 (API 29) emulator or device.
**Steps:**
1. Open **Elevated Access**.
**Expected Result:** **UFM Built-in (Wireless ADB)** is NOT displayed; only Porter, Shizuku, and Shevery appear.
**Pass Criteria:** `UFM_BUILTIN` card is hidden on API < 30.

### TC-012: Settings Backup & Restore (Enabled Toggle Backed Up, Keys Device-Local)
**Covers:** Q12
**Preconditions:** UFM Built-in paired; toggle **Allow App Access** OFF on UFM Built-in.
**Steps:**
1. Open **Settings → Backup & Restore** and export a settings backup.
2. Confirm **Elevated Access Preferences** appears in the backup items list.
3. Toggle **Allow App Access** back ON on UFM Built-in.
4. Import the backup file you just exported.
5. Open **Elevated Access** and check the UFM Built-in toggle and pairing status.
**Expected Result:** The enabled/disabled toggle is restored to OFF, while device-local ADB keys and pairing state are untouched.
**Pass Criteria:** Preference restores accurately without leaking or overwriting ADB keys.

### TC-013: Twin Window Concurrent Pane Independence
**Covers:** Edge Case (Twin Window concurrency)
**Preconditions:** Twin Window Mode open; Left pane inside `Android/data/<pkg>/files/`, Right pane in `Download/`.
**Steps:**
1. Select 2 items in the Right pane.
2. Tap a protected file in the Left pane to open it, then press Back.
**Expected Result:** Left pane opens the protected file cleanly; Right pane keeps its folder and selection intact.
**Pass Criteria:** Right pane state is completely unaffected.

---

## 3. Error States

### TC-014: Unauthorized Protected Folder vs Unauthorized Protected File (Android 14+ SAF-Loop Guard)
**Covers:** FR-07, Q4, Q6
**Preconditions:** Android 14/15 device; UFM Built-in, Porter, Shizuku, and Root all disabled/off.
**Steps:**
1. Navigate into `Android/data`.
2. Confirm the existing inline **Protected System Folder** banner appears inside the browser.
3. Open a protected file entry via **Search** or a **Favorite** shortcut (where the file path is already known).
4. Confirm the modal **Protected Folder Access Required** `UFMStandard` glass dialog appears (not a raw `EACCES` toast or `%1$s` placeholder).
5. Confirm **Enable Elevated Access** is shown and **Grant Folder Access (SAF)** is hidden on Android 14+.
6. Tap **Enable Elevated Access** and confirm it opens **Elevated Access**.
**Expected Result:** Clear actionable guidance with no raw `EACCES` or infinite SAF picker loop on Android 14+.
**Pass Criteria:** Inline card appears for folders; modal glass dialog appears for files and routes to Elevated Access.

### TC-015: Wireless Debugging Off After Reboot / Reconnect / Forget & Re-pair
**Covers:** Edge Case (Wireless Debugging off), Q12
**Preconditions:** UFM Built-in previously paired.
**Steps:**
1. Turn **Wireless debugging** OFF in Android Developer Options.
2. Return to UFM **Elevated Access** and tap **Reconnect**.
3. Confirm status shows **Wireless Debugging Off** and toast explains to enable Wireless Debugging & Wi-Fi.
4. Turn **Wireless debugging** back ON, return to UFM, and tap **Reconnect**.
5. Confirm status transitions to **Connected (Local Wireless ADB)**.
6. Tap **Forget / Re-pair** and confirm card returns to **Not Paired** with **Pair Wireless Debugging** button.
**Expected Result:** Clean state transitions with accurate feedback and working Forget/Re-pair.
**Pass Criteria:** All 3 states (`Wireless Debugging Off` → `Connected` → `Not Paired`) work without crash.

### TC-016: Wrong Pairing Code Retry & 5-Minute Timeout / Cancel
**Covers:** FR-11, Q11
**Preconditions:** Mobile Android 11+ device; UFM Built-in unpaired.
**Steps:**
1. Tap **Pair Wireless Debugging**, open Wireless Debugging → **Pair device with pairing code**.
2. In the notification Direct Reply field, enter an intentionally wrong 6-digit code (`000000`) and send.
3. Confirm notification updates to *"Pairing failed — Invalid or expired code. Tap Enter Pairing Code to try again."* with the Direct Reply input still available.
4. Tap **Cancel** on the notification and confirm the foreground service and notification stop immediately.
**Expected Result:** Wrong code offers immediate retry without crashing; Cancel stops the listener cleanly (and leaving it idle auto-stops after 5 minutes).
**Pass Criteria:** Retry works cleanly and Cancel removes the notification immediately.

### TC-017: Mid-Edit Save-Back Failure Recovery (Retry / Re-authorize / Save As)
**Covers:** FR-04, NFR-03, Q5
**Preconditions:** Protected text file open in edit mode in `TextViewerActivity` with unsaved changes.
**Steps:**
1. Before tapping Save, turn **Wireless debugging** OFF in Quick Settings / Developer Options.
2. Return to `TextViewerActivity` and tap **Save**.
3. Confirm the **Could Not Save to Protected Folder** `UFMStandard` glass dialog appears with **Retry Save**, **Re-authorize Access**, **Save As…**, and **Cancel** — and your unsaved edits remain intact in the editor.
4. Tap **Save As…** and verify a copy is saved safely into `Downloads/` without overwriting any pre-existing file of the same name.
5. Re-enable Wireless Debugging, tap **Save** again, and confirm **Retry Save** succeeds and writes back to the original protected file.
**Expected Result:** Zero data loss; original file is never corrupted; Save As creates a safe copy in Downloads; Retry succeeds once access is restored.
**Pass Criteria:** Unsaved edits stay intact and both Save As and Retry work cleanly.

### TC-018: Notification Permission Denied on Android 13+
**Covers:** Edge Case (notification permission denied)
**Preconditions:** Android 13+ phone; UFM notification permission denied.
**Steps:**
1. Open **Elevated Access** and tap **Pair Wireless Debugging**.
2. Tap **Don't allow** on the Android notification permission prompt.
**Expected Result:** UFM displays a clear rationale explaining why notification permission is needed to enter the pairing code without leaving Settings, and does not crash.
**Pass Criteria:** Graceful rationale message with no crash.

### TC-019: Insufficient Free Storage Guard
**Covers:** NFR-03, Q1
**Preconditions:** Protected file whose size + 100 MB exceeds device available free space (or verified via `ProtectedStagingPolicyTest`).
**Steps:**
1. Tap the oversized protected file.
**Expected Result:** UFM aborts before staging and displays *"Not enough free storage to open this file (requires file size plus 100 MB free)."*
**Pass Criteria:** Clear insufficient-storage message; no partial temp files left behind.

---

## 4. Regression Tests

### TC-020: Normal Local Storage Browsing, Opening & Editing
**Covers:** Regression — standard non-protected file operations
**Steps:**
1. Open `Download/` or `Documents/` in Standalone, Tabbed, and Twin Window browsers.
2. Open a `.txt` file, edit and save it; open an image, PDF, and ZIP file.
**Expected Result:** Opens instantaneously with zero staging dialog or overhead.
**Pass Criteria:** Standard local files bypass staging completely and work identically to before.

### TC-021: Remote ADB Pairing (`AdbPairingActivity`)
**Covers:** Regression — remote ADB Terminal pairing
**Steps:**
1. Open **ADB Terminal → Pair Device**, enter a remote LAN device IP/port (not localhost), and tap Connect.
**Expected Result:** Connects without a 4-second local NSD discovery delay.
**Pass Criteria:** Remote ADB pairing behaves normally with no added latency.

### TC-022: FOSS Flavour Parity (`assembleMobileFossDebug`)
**Covers:** Store flavour verification
**Steps:**
1. Install `mobileFossDebug` APK on device.
2. Open **Elevated Access** and verify **UFM Built-in (Wireless ADB)** is 1st, Recommended, and free with no Google Play dependencies or missing strings.
**Expected Result:** Identical UI and functionality to Google Play build.
**Pass Criteria:** Zero crashes or missing resources in FOSS build.

---

## 5. TV Layout Tests

### TC-023: Android TV Elevated Access D-Pad Focus & 3-State Readability
**Device:** Android TV device or emulator (`assembleTvGoogleDebug` / `assembleTvFossDebug`)
**Steps:**
1. Open **Elevated Access** using the TV remote.
2. Press **DOWN** / **UP** / **LEFT** / **RIGHT** across the **UFM Built-in**, **Porter**, **Shizuku**, and **Shevery** cards and header **Recheck Status** button.
3. Enable a **Colorblind Palette** in Settings and repeat step 2.
**Expected Result:** Every focused button/row displays the standard yellow focus fill (or Colorblind Palette focus fill + leading-edge focus marker) with high-contrast dark text/icons; every unfocused button shows a frosted glass surface with bright white text/icons.
**Pass Criteria:** Zero unreadable unfocused controls and 100% D-pad reachability.

### TC-024: Android TV Local Wireless Debugging Pairing
**Device:** Android TV device or emulator (Android 11+)
**Steps:**
1. In **Elevated Access**, focus **Pair Wireless Debugging** on the **UFM Built-in** card and press **SELECT**.
2. Confirm `AdbPairingTvActivity` opens with the 6-digit PIN row visible and local host/port auto-populated when Wireless Debugging pairing is active.
3. Enter the 6-digit pairing code using the D-pad and select **Connect with PIN**.
**Expected Result:** Pairs cleanly, connects on the separate `_adb-tls-connect._tcp` port, and returns to Elevated Access showing **Connected (Local Wireless ADB)**.
**Pass Criteria:** Pairing and auto-connect succeed via D-pad on Android TV.

### TC-025: Android TV Protected Glass Dialogs (`650dp`, Scrollable, Initial Focus)
**Device:** Android TV device or emulator
**Steps:**
1. With Elevated Access disabled, tap a protected file from Search/Favorites to trigger `dialog_protected_access_tv.xml`.
2. Confirm the primary button (**Enable Elevated Access**) automatically receives initial D-pad focus with yellow highlight + dark text, and **Dismiss** is readable white-on-frosted-glass.
3. Trigger `dialog_protected_save_error_tv.xml` (mid-edit save failure) and press **DOWN** through all 4 buttons (*Retry Save*, *Re-authorize Access*, *Save As…*, *Cancel*).
**Expected Result:** Dialogs render at `650dp` width with smooth vertical scrolling if content overflows and crisp 3-state focus on every button.
**Pass Criteria:** All buttons reachable, focused clearly, and readable when unfocused.

---

## 6. Configuration Change Tests

### TC-026: Rotation Survival (Mobile)
**Steps:**
1. Open **Elevated Access**, rotate to landscape, and rotate back to portrait.
2. Open a protected file in `TextViewerActivity`, enter edit mode, type text, rotate to landscape, and rotate back to portrait.
3. Trigger `ProtectedAccessDialog` or `dialog_protected_save_error` in landscape mode and verify scrolling works cleanly.
**Expected Result:** No crash, no `WindowLeaked`, all buttons reachable via scroll in landscape, and editor state preserved.
**Pass Criteria:** Clean rotation survival with zero crashes or clipped buttons.

### TC-027: Background / Foreground Survival During External Editor Sync
**Steps:**
1. Open a protected file in an external editor, make an edit, save, wait 30 seconds in another app, then return to UFM via Recents.
**Expected Result:** UFM resumes cleanly and syncs the modified staged file back to the protected directory.
**Pass Criteria:** No crash; modified file synced back on resume.

---

## 7. Automated Test Runs

```powershell
# Unit tests (already passing)
.\gradlew.bat testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.ui.elevated.ElevatedAccessResolverTest" --tests "za.kilowatch.ultimatefilemanager.storage.ProtectedStagingPolicyTest" --tests "za.kilowatch.ultimatefilemanager.network.LocalAdbDiscoveryFilterTest" --tests "za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapperTest"

# Single-variant debug builds (run one at a time)
.\gradlew.bat assembleMobileGoogleDebug
.\gradlew.bat assembleMobileFossDebug
.\gradlew.bat assembleTvGoogleDebug
.\gradlew.bat assembleTvFossDebug

# Translation verification
python -u translate_strings.py verify
```
Expected: All unit tests pass with 0 failures, all variants build cleanly, and translations pass verification.

---

## Test Results Log

| ID | Description | Result | Notes |
|----|-------------|--------|-------|
| TC-001 | Mobile UFM Built-in Wireless Debugging Pairing | ⬜ Not run | |
| TC-002 | Protected Subfolder Navigation (`Android/data`, `obb`, `/data`) | ⬜ Not run | |
| TC-003 | Built-In Viewers Across All 6 Entry Points | ⬜ Not run | |
| TC-004 | External Apps & Open With | ⬜ Not run | |
| TC-005 | Built-In Editor Save-Back | ⬜ Not run | |
| TC-006 | External-Editor Auto-Sync on Resume | ⬜ Not run | |
| TC-007 | Porter/Shizuku Fallback When UFM Built-in Disabled | ⬜ Not run | |
| TC-008 | Large File (>5 MB) Progress & Cancellation | ⬜ Not run | |
| TC-009 | Automatic Staged Cleanup & Cache Protection | ⬜ Not run | |
| TC-010 | Special Filenames, Symlinks & Zero-Byte Files | ⬜ Not run | |
| TC-011 | Android 10 (API 29) Card Hiding | ⬜ Not run | |
| TC-012 | Settings Backup & Restore | ⬜ Not run | |
| TC-013 | Twin Window Concurrent Pane Independence | ⬜ Not run | |
| TC-014 | Unauthorized Folder vs File & Android 14+ SAF Guard | ⬜ Not run | |
| TC-015 | Wireless Debugging Off / Reconnect / Forget & Re-pair | ⬜ Not run | |
| TC-016 | Wrong Pairing Code Retry & Cancel / Timeout | ⬜ Not run | |
| TC-017 | Mid-Edit Save-Back Failure Recovery | ⬜ Not run | |
| TC-018 | Notification Permission Denied (Android 13+) | ⬜ Not run | |
| TC-019 | Insufficient Free Storage Guard | ⬜ Not run | |
| TC-020 | Normal Local Storage Regression | ⬜ Not run | |
| TC-021 | Remote ADB Pairing Regression | ⬜ Not run | |
| TC-022 | FOSS Flavour Parity | ⬜ Not run | |
| TC-023 | Android TV Elevated Access 3-State Focus | ⬜ Not run | |
| TC-024 | Android TV Local Wireless Debugging Pairing | ⬜ Not run | |
| TC-025 | Android TV Protected Glass Dialogs | ⬜ Not run | |
| TC-026 | Rotation Survival (Mobile) | ⬜ Not run | |
| TC-027 | Background / Foreground Survival | ⬜ Not run | |

Legend: ✅ Pass · ❌ Fail · ⚠️ Pass with issues · ⬜ Not run

---

## Summary
- Total: 27 tests
- Passed: 0
- Failed: 0
- Blocked: 0
- **Overall: PENDING DEVICE EXECUTION**
