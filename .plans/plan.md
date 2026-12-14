# Implementation Plan: User-Reported Fixes & Player Enhancements (v2.3.1 Feedback)

## Goals
Resolve all five user-reported issues from [error.txt](file:///F:/Share/UFM/error.txt) in accordance with [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
1. **Local Network Access:** Add an optional Local Network Access onboarding item (Android 17+ / API 37+ only) and enforce the "Allow Local Network Access" prompt before WebDAV setup (LAN hosts / timeouts) and Elevated Access / Wireless ADB pairing.
2. **"Save to…":** Support `Intent.EXTRA_TEXT` / `ClipData.Item.text` exports (`.txt`, `.csv`, etc.) alongside stream URIs, always display file/source metadata cleanly, and auto-rename duplicate filenames (`name (1).ext`) across Local, SAF, and Network destinations.
3. **Internal Player (mpv Pro) External Tracks:** Add `addExternalAudio(...)` to `MpvVideoEngine`, integrate UFM's unified Local + Network/Cloud file picker (`EXTRA_PICKER_MODE`) with an optional system picker fallback for both external subtitles and external audio, and expose them in both `PlayerQuickMenuDialog` and `UFMPlayerActivity`'s track sheets.
4. **Internal Player Landscape Insets:** Fix `topBar` in `UFMPlayerActivity` to apply `systemBars.right` and `displayCutout` insets so `btnQuickMenu` never overlaps the 3-button software navigation bar in landscape.
5. **Twin Window Independent Pane Navigation:** Decouple pane Back/Up clicks at storage root from `Activity.onBackPressedDispatcher` and introduce an in-pane `TwinPaneRootPickerFragment` so each pane navigates independently (including to mounted SMB/network servers) without syncing the opposite pane or closing Twin Window.

---

## Architecture Overview

```
1. Local Network Access
   PermissionItemFactory ──(API 37+)──▶ WelcomeActivity (optional item)
   WebDavSetupActivity   ──(LAN host or timeout)──▶ LocalNetworkPermissionManager.checkOrRequest()
   ElevatedAccessActivity / AdbPairing*Activity ──▶ LocalNetworkPermissionManager.checkOrRequest()

2. "Save to…"
   ShareReceiverHelper.extractSharePayload() ──▶ Stream URIs OR Text payload (EXTRA_TEXT + EXTRA_SUBJECT/TITLE)
   ShareReceiverActivity ──▶ Always populates layoutFileInfo; resolveUniqueName ("name (1).ext") for Local/SAF/Network

3. Internal Player External Tracks
   UFMPlayerActivity (QuickMenu / TrackSheet)
     ├── UFM Unified Picker (StorageBrowserActivity EXTRA_PICKER_MODE=true) ──▶ Local path or cached Network/Cloud path
     └── System Picker (OpenDocument) ──▶ content:// URI
   MpvVideoEngine.addExternalAudio() ──▶ MpvNativeBridge.command("audio-add", path, "select")

4. Internal Player Landscape Insets
   UFMPlayerActivity.initViews() ──▶ topBar uses max(systemBars.left, cutout.left) & max(systemBars.right, cutout.right)

5. Twin Window Pane Navigation
   FileBrowserFragment / NetworkBrowserFragment (at root in Twin Window)
     └── onNavigateAtRoot?.invoke() ──▶ TwinWindowActivity.showInPaneRootPicker(paneIndex)
           └── TwinPaneRootPickerFragment ──▶ setupLocalPane / setupNetworkPane / setupAppPane (paneIndex)
```

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinPaneRootPickerFragment.kt` — In-pane Storage & Network Root Picker for Twin Window
- **What:** A lightweight `Fragment` hosted inside `R.id.pane1` or `R.id.pane2` when the user taps Back/Up at a pane's storage root in `TwinWindowActivity`.
- **Key details:**
  - Accepts `paneIndex: Int` argument and callbacks `onLocalSelected(mountPath, label)`, `onNetworkSelected(shareId)`, `onCloudSelected(storageId)`, `onAppsSelected()`, and `onCloseTwinRequested()`.
  - Lists Local/SD/USB/SAF volumes (`StorageBrowserActivity.getConnectedStorages(context, localOnly = true)`), saved Network Shares (`NetworkShareRepository.getInstance(context).getAll()` filtering `!share.isCredentialsStripped`), Online Cloud Storages (`OnlineStorageRepository.getInstance(context).getAll()`), and Apps.
  - Supports Mobile touch and Android TV D-pad focus (using `ColorblindPalette` focus highlight, frosted glass unfocused items, bright primary text).
  - Respects `TwinWindowActivity`'s pending Copy/Move "Paste Here" bar (cannot paste *into* the picker itself, but preserves clipboard/selection state until a target folder is opened).

### `app/src/main/res/layout/fragment_twin_pane_root_picker.xml` & `app/src/main/res/layout/fragment_twin_pane_root_picker_tv.xml` — Mobile & TV layouts for `TwinPaneRootPickerFragment`
- **What:** Header with pane title + Close Twin Window button (`btnCloseTwin`) + RecyclerView (`scrollbars="vertical"`, `fadeScrollbars="true"`).
- **Key details:** Follows `UFMStandard` frosted glass card styling on Mobile and TV Focus/Unfocused Readability Standards on TV.

---

## Files to Modify

### Area 1: Local Network Access & Onboarding
1. **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalNetworkPermissionManager.kt`**
   - Add `extractHost(hostOrUrl: String?): String` (parses `http://` / `https://` / `dav://` URLs via `Uri.parse` / `URI` to extract the raw host).
   - Add `isLocalOrLanHost(hostOrUrl: String?): Boolean` (checks private IPv4 ranges `10.x`, `172.16-31.x`, `192.168.x`, link-local `169.254.x`, `.local`, `.lan`, `.home`, single-label hostnames without dots, and IPv6 ULA/link-local `fe80::`/`fc00::`/`fd00::`, excluding loopback).
2. **`app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/PermissionItem.kt`** & **`WelcomeActivity.kt`**
   - In `PermissionItemFactory.createPermissionItems(context)` (lines 40–132), add a `local_network` `PermissionItem` gated by `LocalNetworkPermissionManager.isEnforced()` (Android 17+ / API 37+ only) with `isOptional = true` and `permissions = listOf(LocalNetworkPermissionManager.PERMISSION)`.
   - In `WelcomeActivity.kt`, handle `local_network` in `checkPermissionStatus` and `requestPermissionForItem` (using `LocalNetworkPermissionManager.checkOrRequest` or `permissionLauncher`).
3. **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/WebDavSetupActivity.kt`**
   - Register `localNetworkPermissionLauncher` (`ActivityResultContracts.RequestPermission()`) + `pendingLocalNetAction`.
   - In `attemptConnect(...)` (lines 168–252):
     - Before calling `WebDavShareClient.verifyConnection(testShare)`, extract host from `url` and if `LocalNetworkPermissionManager.isLocalOrLanHost(url)` and `!LocalNetworkPermissionManager.hasPermission(this)`, call `LocalNetworkPermissionManager.checkOrRequest(...)` and return until granted.
     - In the `catch` / failure handler of `verifyConnection`: if connection fails with timeout/unreachable error and `!LocalNetworkPermissionManager.isLoopbackAddress(host)` and `!LocalNetworkPermissionManager.hasPermission(this)`, present `LocalNetworkPermissionManager.checkOrRequest(...)` with retry on grant instead of leaving the user with a raw `i/o timeout` error.
4. **`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessActivity.kt`**
   - Register `localNetworkPermissionLauncher` (`ActivityResultContracts.RequestPermission()`) + `pendingLocalNetAction`.
   - Gate `startLocalAdbPairing()` (lines 800–815), `reconnectLocalAdb()` (lines 870–887), and `onCreate` auto-connect (lines 301–306) with `LocalNetworkPermissionManager.checkOrRequest(...)` before launching `LocalAdbPairingService` or `LocalElevatedAdbManager`.
5. **`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/AdbPairingActivity.kt`** & **`AdbPairingTvActivity.kt`**
   - Store `pendingLocalNetAction: (() -> Unit)?` so granting via the OS permission dialog immediately executes the pending Scan/Connect action without requiring a second tap.
   - In `AdbPairingTvActivity.kt` (lines 81–91), check `LocalNetworkPermissionManager.hasPermission(this)` before starting `LocalAdbDiscovery.observePairingService` in `onCreate`.

### Area 2: "Save to…" (`ShareReceiverActivity` & `ShareReceiverHelper`)
6. **`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/ShareReceiverHelper.kt`**
   - Add `SharedTextPayload(val text: String, val fileName: String, val mimeType: String, val sizeBytes: Long)` and `extractTextPayload(intent: Intent): SharedTextPayload?` reading `Intent.EXTRA_TEXT` / `ClipData.Item.text`, deriving filename from `Intent.EXTRA_SUBJECT` / `Intent.EXTRA_TITLE` (or first-line / timestamp fallback) and extension from `intent.type` (e.g. `.txt`, `.csv`, `.json`, `.md`).
   - Update `sanitizeFileName()` so Unicode dashes/spaces (like `––`) and multiple dots are preserved cleanly while only illegal filesystem characters (`[/\\:*?"<>|]` and control chars) are replaced.
   - Add `formatDuplicateName(fileName: String, counter: Int): String` using `"$baseName ($counter).$ext"` (matching `"apps-2026-12-07 (1).json"`).
7. **`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/ShareReceiverActivity.kt`**
   - Support both URI items (`extractUris`) and text payloads (`extractTextPayload`) in `extractShareIntent()`, converting text payloads into an in-memory/temp-backed `SharedItem` so `showFileInfo()` always populates `layoutFileInfo` (filename, byte size, icon) and `layoutEmpty` is only shown when neither URIs nor text exist.
   - Improve `resolveCallingApp()` (`lines 172–183`) to fall back to `Activity.getReferrer()` / `EXTRA_REFERRER` if `callingPackage` is null, and hide `txtFileSource` (rather than showing `"Receiving file from "`) when the source app cannot be determined.
   - Update `saveToLocal()` (lines 389–432) and `saveToNetwork()` (lines 434–485) to use `ShareReceiverHelper.formatDuplicateName(name, counter)` (`name (1).ext`) and check existence before writing—including listing/checking target directory on Network shares (`SmbShareClient`, `WebDavShareClient`, `FtpShareClient`, `SshShareClient`, etc.) so repeated saves auto-rename instead of failing or overwriting.
8. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/SafTreeManager.kt`**
   - Fix `getDocumentUriForPath()` (lines 250–253) so `docUriCache[norm]` is only populated when the document actually exists (preventing stale cache hits on non-existent files during duplicate checks) and ensure `openOutputStream()` handles extensionless/unmapped MIME types (e.g. `.md`, `.csv`) cleanly.

### Area 3: Internal Player (mpv Pro) — External Subtitles & External Audio
9. **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/VideoPlaybackEngine.kt`** & **`StandardVideoEngine.kt`**
   - Add `fun addExternalAudio(pathOrUri: String, isUri: Boolean = false)` to `VideoPlaybackEngine` (no-op in `StandardVideoEngine`).
10. **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/engine/MpvVideoEngine.kt`**
    - Implement `addExternalAudio(pathOrUri: String, isUri: Boolean)`:
      - Handle `content://` URIs (copy to `cacheDir` temp audio file on `Dispatchers.IO` with size guard/streaming), `http://127.0.0.1:` proxy URLs, and local file paths (`File(trimmed).canonicalPath`).
      - Execute `MpvNativeBridge.command("audio-add", resolvedPath, "select")` so mpv loads and immediately switches to the new audio stream for the current session, then call `refreshTracksAndChapters()` (with delayed refresh) and show an error callback if loading fails.
11. **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/PlayerQuickMenuDialog.kt`**
    - Add `fun onAddExternalAudio()` to `PlayerQuickMenuDialog.Listener` and wire a new "Add External Audio" action row in Section 5 alongside "Add External Subtitle".
12. **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt`**
    - Add `unifiedMediaPickerLauncher` (`ActivityResultContracts.StartActivityForResult()`) launching `StorageBrowserActivity` with `FileBrowserActivity.EXTRA_PICKER_MODE = true` and `EXTRA_PICKER_EXTENSIONS` (for subtitles: `"srt,ass,ssa,vtt,sub,idx,sup,smi"`; for audio: `"mp3,aac,m4a,flac,ogg,opus,ac3,dts,wav,wma,mka"`).
    - Provide a small UFMStandard glass choice dialog (Mobile + TV compliant) or direct unified picker with a "System Picker" button so users can browse Local + Network/Cloud storages seamlessly (and still access the system `OpenDocument` picker if desired).
    - Add "Add External Subtitle…" and "Add External Audio…" action rows directly inside `showTrackSheet(MODE_SUBTITLE)` and `showTrackSheet(MODE_AUDIO)` (in `isMpvMode`), as well as wiring `onAddExternalAudio()` from `PlayerQuickMenuDialog`.
    - Ensure all new/updated buttons in `showTrackSheet` and picker dialogs on Android TV comply with Focused (yellow highlight, dark text/icons), Selected/Checked (accent surface + 2dp border, white text), and Unfocused (frosted glass + bright white text/icons) standards.

### Area 4: Internal Player — Landscape Menu Button Insets
13. **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt`**
    - In `initViews()` `setOnApplyWindowInsetsListener` (lines 1740–1776):
      - Read `WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()`.
      - Apply `leftPadding = if (isTv) dp(24) else (insets.left + dp(16))` and `rightPadding = if (isTv) dp(24) else (insets.right + dp(16))` to `topBar` (instead of reusing `systemBars.left` for both sides).
      - Call `ViewCompat.requestApplyInsets(mainView)` after `onConfigurationChanged` re-inflates the layout.

### Area 5: Twin Window — Independent Pane Navigation
14. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt`** & **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt`**
    - Add `var onNavigateAtRoot: (() -> Unit)? = null`.
    - In `FileBrowserFragment.navigateBack()` (lines 3853–3857) and `NetworkBrowserFragment.navigateUp()` (lines 2167–2173): when `handleBackPress()` returns `false`, if `isTwinWindow && onNavigateAtRoot != null`, call `onNavigateAtRoot?.invoke()` instead of `activity?.onBackPressedDispatcher?.onBackPressed()`.
15. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt`**
    - Wire `fragment.onNavigateAtRoot = { showInPaneRootPicker(index) }` in `setupLocalPane(index, ...)` and `setupNetworkPane(index, ...)`, capturing the exact pane `index` (`1` or `2`).
    - Implement `showInPaneRootPicker(paneIndex: Int)` using `replacePane(paneIndex, TwinPaneRootPickerFragment.newInstance(paneIndex))`.
    - Guard `onStop()` (lines 391–433) and `onActionRequested()` (lines 1087–1109) when either pane is showing `TwinPaneRootPickerFragment`.
    - Keep `btnCloseTwin` (and system Back when already on root picker with no back stack) as the explicit way to exit Twin Window.

### Localization & Documentation
16. **`app/src/main/res/values/strings.xml`** & **`CHANGELOG.md`**
    - Add new English strings (`perm_local_network_title`, `perm_local_network_desc`, `player_add_external_audio`, `player_ext_audio_mpv_hint`, `player_picker_title`, `player_picker_ufm`, `player_picker_system`, `twin_root_picker_title`, etc.) and run `python -u translate_strings.py verify` during `/implement`.
    - Update `CHANGELOG.md` under the current version header (no version bump) at the end of `/implement`.

---

## Data Model
- `ShareReceiverHelper.SharedTextPayload`: `text: String`, `fileName: String`, `mimeType: String`, `sizeBytes: Long` (ephemeral in-memory model for `ACTION_SEND` text shares).
- `PermissionItem` (`id = "local_network"`, `isOptional = true`, `permissions = listOf("android.permission.ACCESS_LOCAL_NETWORK")`) — no schema or SharedPreferences changes.
- No Room database or `SettingsBackupManager` changes required.

---

## Dependencies
- No new third-party dependencies required. Uses existing `MpvNativeBridge`, `StorageBrowserActivity` (`EXTRA_PICKER_MODE`), `LocalNetworkPermissionManager`, `SafTreeManager`, and `NetworkShareRepository`.

---

## Test Plan
- **Unit Tests (`./gradlew testFossDebugUnitTest`):**
  - `ShareReceiverHelperTest`: test `EXTRA_TEXT` + `EXTRA_SUBJECT` extraction (`.txt`, `.csv`), Unicode dash filename sanitization (`Package info –– com.magic.apps.pack.view.txt`), and `formatDuplicateName` (`name (1).ext`, `name (2).ext`).
  - `LocalNetworkPermissionManagerTest`: test `extractHost` and `isLocalOrLanHost` for LAN IPs (`192.168.1.50`), `.local`, `localhost`, and public HTTPS URLs.
- **Build Verification:**
  - `./gradlew assembleFossDebug` and `./gradlew assembleGoogleDebug` (ensure zero compilation or resource errors across flavours).
- **Manual / On-Device Verification (Mobile + Android TV):**
  1. **Local Network Access:** Clear app data on Android 17+ → verify Local Network Access appears in "Grant Permissions" (optional); deny/revoke it → attempt adding WebDAV LAN server & Wireless ADB Elevated Access → verify "Allow Local Network Access" dialog appears instead of timing out or hanging.
  2. **"Save to…":** Export `.txt`, `.csv`, `.md`, `.json` from Package Info (and repeat `.json`/`.md` twice) → verify panel shows filename/size/source cleanly and saves `apps-YYYY-MM-DD (1).json`.
  3. **Internal Player External Tracks:** Play a video in mpv Pro → load external `.srt` and external `.mp3`/`.aac` from both Local and SMB share → verify immediate track switch and playback.
  4. **Landscape Menu Insets:** Rotate Mobile to landscape with 3-button nav bar enabled → tap top-right 3-dot menu button → verify Quick Menu opens without triggering system Back.
  5. **Twin Window Navigation:** Select `/Internal Storage/DCIM/Screenshots` → Copy → Twin Window → tap lower pane's top-left Back arrow → verify only lower pane navigates to Root Picker, select mounted SMB server, and verify "Paste Here (1)" remains intact without affecting upper pane or closing Twin Window.
  6. **Android TV Focus/Readability:** Verify all new/updated TV dialogs and `TwinPaneRootPickerFragment` TV layout pass Focused, Selected/Checked, and Unfocused readability checks.

---

## Risks & Mitigations
- **Risk:** Downloading a large external audio file from a slow SMB/WebDAV share via `NetworkBrowserActivity.downloadAndReturnFile` could take several seconds.
  - **Mitigation:** `NetworkBrowserActivity` already shows a `"Fetching <filename>..."` progress indicator on `Dispatchers.IO`; if cancelled or failed, playback of the main video continues uninterrupted with a non-fatal toast.
- **Risk:** `SafTreeManager.getDocumentUriForPath` cache fix could affect other SAF operations if not carefully scoped.
  - **Mitigation:** Only cache `docUriCache[norm]` when `exists` is verified or `createFile` succeeds, and add unit/integration checks around SAF duplicate creation.
- **Risk:** Network share existence check in `ShareReceiverActivity.saveToNetwork` varies by protocol client.
  - **Mitigation:** Use each share client's existing `listFiles(parentPath)` (or `exists`) helper to check for collisions in the target folder once before uploading, generating `name (1).ext` locally.
