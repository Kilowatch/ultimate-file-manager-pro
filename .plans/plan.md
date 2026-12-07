# Implementation Plan: Protected Data Folder Access, File Opening & UFM Built-in Elevated Access

## Goals
Resolve all root causes behind `"Unable to open file EACCES (Permission denied)"` when browsing or opening files/subfolders inside `Android/data`, `Android/obb`, and Root-protected paths (`/data`, `/data/data`, etc.), and add **UFM Built-in Elevated Access** (local Wireless Debugging with Shizuku-style automatic pairing detection and Direct Reply notification code entry) placed **1st** in the Elevated Access screen ahead of Porter, Shizuku, and Shevery — satisfying every requirement in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):

1. **Zero `EACCES` on subfolder navigation** inside `Android/data`, `Android/obb`, and `/data` across tap, D-pad/keyboard, Go-To-Path, symlinks, and initial-path restore (FR-01).
2. **Seamless opening in all built-in viewers & external apps (Open With)** across all 6 entry points (Standalone, Tabbed, Twin Window, Search, Storage Analyzer, Categories) and all authorized backends (`UFM_BUILTIN`, Porter, Shizuku, Shevery, SAF, Root) (FR-02, FR-03, FR-05).
3. **Atomic save-back & external-editor auto-sync on resume** with a 3-option failure recovery dialog (*Retry*, *Re-authorize Access*, *Save As*) in `TextViewerActivity` (FR-04, Q3, Q5).
4. **Delayed cancellable glass progress dialog** (>300 ms or >5 MB, bounded by `fileSize + 100 MB` free space) and **automatic staging cleanup** (immediate on built-in viewer close; 24 h TTL + 250 MB LRU cap on resume for external apps; protected from `UfmApplication`'s 1-hour cache purge) (FR-06, FR-08, Q1, Q2).
5. **Actionable `UFMStandard` glass permission guidance dialog** (mobile + `_tv.xml` with 3-state TV focus compliance) when permissions are missing/revoked, keeping the existing inline Protected Folder card for inaccessible folders (FR-07, FR-09, Q4, Q6).
6. **UFM Built-in Elevated Access (Wireless ADB)** placed **1st** in Elevated Access with the *"Recommended"* badge (moved from Porter), hidden on API < 30, lazy on-demand pooled connection (no permanent status-bar notification), Shizuku-style `_adb-tls-pairing._tcp` auto-detection + Direct Reply notification (5-min timeout + Cancel) on Mobile, D-pad pairing on Android TV, Settings Backup registration for enabled state (keys kept device-local), and free for all users (FR-10, FR-11, FR-12, Q7–Q13).

---

## Architecture Overview

### Root Causes Found During Research
1. **`UfmFileProvider` misses `Android/data` and `Android/obb`:** `file_paths.xml:3` matches `<external-path name="external" path="." />` before `<root-path>`, so URIs arrive as `/external/Android/data/...`. `UfmFileProvider.openFile` (`UfmFileProvider.kt:41, 72`) only intercepts `/root/` and `/root_staging/`, and `RootShellWrapper.isRootPath()` (`RootShellWrapper.kt:149-160`) explicitly returns `false` for `/storage/...`, causing fallthrough to unprivileged `ParcelFileDescriptor.open()` → `EACCES`.
2. **Built-in viewers receive raw `EXTRA_FILE_PATH` with no elevated staging:** `FileViewerRouter.openInBuiltInViewer` (`FileViewerRouter.kt:296-342`) passes `file.absolutePath` directly. None of the 9+ built-in viewers (`ImageViewerActivity`, `PdfViewerActivity`, `UFMPlayerActivity`, `ZipViewerActivity`, `SevenZipViewerActivity`, `SpreadsheetViewerActivity`, `EpubViewerActivity`, `PresentationViewerActivity`, `TextViewerActivity`) support `ShizukuShellWrapper`, and 7 of them lack `RootShellWrapper` support too.
3. **Subfolder navigation & symlink gaps:**
   - Keyboard `onOpen()` in `FileBrowserActivity.kt:2520-2525` and `FileBrowserFragment.kt:1180-1185` checks raw `File(path).isDirectory` (returns `false` on EACCES).
   - `ShizukuShellWrapper.listFiles()` (`ShizukuShellWrapper.kt:397, 413`) runs `stat` without `-L`, flagging directory symlinks as files.
   - `ShizukuShellWrapper.resolvePrimaryPrefix()` (`ShizukuShellWrapper.kt:248-265`) tests `test -d '$cand/Android'` instead of `Android/data` readability.
   - `FileBrowserActivity.kt:658-659` (`EXTRA_INITIAL_PATH`) and `8101-8112` (Go-To-Path) check raw `File.exists()` without checking elevated/root backends.
4. **Unformatted error strings & cache hazards:**
   - `R.string.unable_to_open_file_emessage` (`"Unable to open file: %1$s"`) is called with zero format arguments in 5 places (`FileBrowserActivity.kt:6201`, `SearchActivity.kt:2297`, `StorageAnalyzerActivity.kt:1130`, `CategoryFilesActivity.kt:209`, `StorageBrowserActivity.kt:3655`).
   - `UfmApplication.purgeOldCacheFiles()` (`UfmApplication.kt:780-797`) deletes any `cacheDir` entry > 1 hour old without excluding staging directories or checking for unsynced edits.
   - `StorageAnalyzerActivity`, `CategoryFilesActivity`, and `StorageBrowserActivity` do not run pending staging sync-back on `onResume()`.

### High-Level Design

```mermaid
flowchart TD
    UI["6 Entry Points<br/>(FileBrowser Activity/Fragment, Search,<br/>StorageAnalyzer, CategoryFiles, StorageBrowser)"] --> Opener["ProtectedFileOpener<br/>(Auth check + >300ms/>5MB glass progress + cancel)"]
    Opener -->|Unauthorized / Revoked| Guidance["ProtectedAccessDialog<br/>(UFMStandard Mobile + TV 3-state)"]
    Opener -->|Authorized| Staging["ProtectedFileStagingManager<br/>(cacheDir/protected_staging + .meta.json<br/>+ 100MB free-space guard + TTL/250MB LRU)"]

    Staging --> LocalAdb["LocalElevatedAdbManager<br/>(1st priority: localhost TLS-ADB<br/>pooled on-demand, API 30+)"]
    Staging --> Shizuku["ShizukuShellWrapper<br/>(Porter / Shizuku / Shevery)"]
    Staging --> Root["RootStagingManager / RootShellWrapper<br/>(/data, /system, POSIX + SELinux)"]
    Staging --> SAF["SafTreeManager<br/>(ContentResolver streams)"]

    Staging -->|Staged File + Original Path Extras| Router["FileViewerRouter & Built-in Viewers<br/>(Immediate cleanup on close)"]
    Staging -->|UfmFileProvider URI| External["External Apps & Open With<br/>(Sync-back on close & onResume)"]
    Router --> TextEd["TextViewerActivity<br/>(Atomic save-back + 3-option failure dialog)"]

    Pairing["LocalAdbPairingService<br/>(FGS connectedDevice + RemoteInput Direct Reply<br/>+ 5-min timeout + Cancel)"] --> NSD["LocalAdbDiscovery<br/>(NsdManager _adb-tls-pairing & _adb-tls-connect<br/>filtered to local device IPs)"]
    NSD --> LocalAdb
```

### Architectural Decisions
1. **Stage-at-Router Boundary:** Staging protected files into `cacheDir/protected_staging/<hash>/<name>` before dispatching to `FileViewerRouter` makes **all 9+ built-in viewers** (image, PDF, video/audio, ZIP, 7z, spreadsheet, presentation, EPUB, text/code, APK installer) work immediately with zero `EACCES` errors, while preserving original filename/path via extras (`EXTRA_PROTECTED_ORIGINAL_PATH`, `EXTRA_PROTECTED_BACKEND`) and cleaning up on close.
2. **Backend Priority Order in `ShizukuShellWrapper`:** When accessing `Android/data` or `Android/obb`, `ShizukuShellWrapper` delegates to `LocalElevatedAdbManager` **first** if API ≥ 30, `UFM_BUILTIN` is enabled in `ElevatedAccessPreferenceManager`, and local Wireless Debugging is paired & reachable; otherwise it falls through to Porter → Shizuku → Shevery via Porter SDK.
3. **Pure-Logic Unit Testability:** `ElevatedAccessResolver` and `ProtectedStagingPolicy` (TTL/LRU/storage-margin decisions) remain pure Kotlin with **zero `android.util.Log` calls**, keeping plain-JVM JUnit tests fast and green without `isReturnDefaultValues = true`.
4. **No New Third-Party Dependencies:** Reuses existing `libadb-android:3.1.1`, `EncryptedSharedPreferences`, Android `NsdManager`, and `NotificationCompat` + `RemoteInput`.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalAdbDiscovery.kt` — Local NSD/mDNS Discovery for Wireless Debugging
- **What:** Discovers `_adb-tls-pairing._tcp` and `_adb-tls-connect._tcp` on the local device using Android `NsdManager` (`registerServiceInfoCallback` on API 34+, `resolveService` on API 30–33) with a `WifiManager.MulticastLock`.
- **Key details:**
  - `data class LocalAdbEndpoint(val host: String, val port: Int, val serviceName: String)`
  - Filters resolved service hosts strictly against `getLocalDeviceIpAddresses()` (`NetworkInterface.getNetworkInterfaces()` IPv4/IPv6 + `127.0.0.1`/`::1`) so UFM never pairs/connects to another device on the LAN.
  - Exposes `observePairingService(context): Flow<LocalAdbEndpoint>` and `discoverConnectEndpoint(context, timeoutMs = 4000L): LocalAdbEndpoint?`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalElevatedAdbManager.kt` — On-Demand Pooled Local Wireless ADB Backend
- **What:** Manages device-local TLS-ADB pairing and lazy on-demand pooled connection to `localhost` `adbd` (`uid=2000`) for `Android/data` and `Android/obb` access without a permanent status-bar notification (Q9).
- **Key details:**
  - Reuses UFM's existing RSA-2048 keypair & X.509 cert stored in `EncryptedSharedPreferences("adb_keys_secure")` (device-local, excluded from Settings Backup per Q12).
  - Tracks paired state (`isPaired(context)`, `markPaired(context)`, `forgetPairing(context)`).
  - `suspend fun pair(context, host, port, code): Result<Unit>` — runs `PairingConnectionCtx` via `libadb-android`, marks paired on success, then attempts `connectLocal(context)`.
  - `suspend fun ensureConnected(context): Boolean` — returns immediately if pooled `AdbConnection` is alive; otherwise discovers `_adb-tls-connect._tcp` via `LocalAdbDiscovery` and connects lazily.
  - `fun runCommand(context, cmd): Pair<Int, List<String>>` — runs `exec:sh -c <cmd>` over the pooled connection, retrying once on broken pipe.
  - `fun openExecInputStream(context, cmd): InputStream` / `fun openExecOutputStream(context, cmd): OutputStream` — 8-bit clean binary streaming for large files with progress & cancellation.
  - Exposes `StateFlow<LocalAdbState>` (`NOT_PAIRED`, `SEARCHING_PAIRING`, `WIRELESS_DEBUGGING_OFF`, `CONNECTED`) for `ElevatedAccessActivity`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalAdbPairingService.kt` — Shizuku-Style Mobile Pairing Foreground Service
- **What:** Foreground service (`foregroundServiceType="connectedDevice"`) started while UFM is in the foreground before opening Developer Options. Listens for `_adb-tls-pairing._tcp` via `LocalAdbDiscovery` and manages the interactive Direct Reply notification (FR-11, Q11).
- **Key details:**
  - Notification channel: `ufm_local_adb_pairing_channel` (`IMPORTANCE_HIGH`), ID `7004`.
  - State 1: *"Searching for pairing service…"* + **Cancel** action + **5-minute auto-timeout** coroutine (Q11).
  - State 2 (service detected): Updates notification with `RemoteInput.Builder(KEY_PAIRING_CODE)` + `PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT` targeting `LocalAdbPairingReceiver`, plus **Cancel** action.
  - State 3 (result): Updates notification to *"Pairing successful!"* (auto-dismissable) and stops foreground service, or *"Pairing failed — tap Reply to try again"* on wrong/expired code.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LocalAdbPairingReceiver.kt` — Direct Reply & Cancel BroadcastReceiver
- **What:** Handles `ACTION_SUBMIT_PAIRING_CODE` (extracting 6-digit code via `RemoteInput.getResultsFromIntent`) and `ACTION_CANCEL_PAIRING`, forwarding to `LocalAdbPairingService` without opening an Activity over Settings.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/ProtectedStagingPolicy.kt` — Pure-Kotlin Cleanup & Space Policy
- **What:** Pure-Kotlin, `android.util.Log`-free decision helper (100% plain-JUnit testable) implementing:
  - Free-space check: `hasSufficientSpace(availableBytes, fileSizeBytes, safetyMarginBytes = 100L * 1024 * 1024): Boolean` (Q1).
  - Progress-dialog threshold: `shouldShowProgressImmediately(fileSizeBytes): Boolean` (`> 5 MB`, Q1).
  - TTL + LRU eviction planner: `selectEntriesToEvict(entries, nowMs, ttlMs = 24h, maxTotalBytes = 250MB): List<Entry>` — strictly skips any entry where `isModified == true` (Q2).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/ProtectedFileStagingManager.kt` — Unified Protected File Staging & Sync-Back
- **What:** Unified staging, streaming, atomic save-back, and cleanup manager across all 4 protected backends (`UFM_BUILTIN`, `SHIZUKU`, `ROOT`, `SAF`).
- **Key details:**
  - Cache root: `cacheDir/protected_staging/<sha256(originalPath).take(16)>/<fileName>` + `.meta.json` (`originalPath`, `stagedPath`, `backend`, `safUri`, `octalMode`, `owner`, `group`, `selinuxContext`, `originalSize`, `originalLastModified`, `stagedInitialHash`, `stagedInitialMtime`, `stagedInitialSize`, `isBuiltInViewer`).
  - `enum class ProtectedBackend { UFM_BUILTIN, SHIZUKU, ROOT, SAF }`
  - `fun requiresStaging(context, file): ProtectedBackend?` — detects protected `Android/data`/`Android/obb`, `/data`/`/system` root paths, `ShizukuFile`/`RootFile`, or unreadable local files (`!file.canRead()`).
  - `suspend fun stageFile(context, originalPath, backend, safUri, isBuiltInViewer, onProgress): Result<StagedFileHandle>` — enforces `ProtectedStagingPolicy.hasSufficientSpace`, streams with progress & coroutine cancellation, deletes partial file on cancel/failure.
  - `suspend fun saveBack(context, originalPath, sourceFile, backend, safUri): Result<Unit>` — atomic write via temp file + `mv -f` (or safe write for SAF/FUSE) so original file is never corrupted on mid-write failure (NFR-03); preserves POSIX/SELinux metadata for Root.
  - `fun syncAllPendingAsync(context, onComplete)` — syncs all modified external-app staged files across `protected_staging` AND delegates to `RootStagingManager.syncAllPendingAsync`, then runs `ProtectedStagingPolicy.selectEntriesToEvict` cleanup (24 h TTL + 250 MB LRU cap).
  - `fun cleanupBuiltInViewerFile(context, originalPath)` — immediately deletes staged copy after built-in viewer closes (once any save-back completes, Q2).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ProtectedFileOpener.kt` — Centralized Protected-File Open Coordinator
- **What:** Single entry point called by all 6 browser/entry-point screens when opening a file.
- **Key details:**
  - If file is normal & readable → delegates directly to `FileViewerRouter.openFile(...)`.
  - If file is protected & no authorized backend is available (or permission was revoked mid-session) → shows `ProtectedAccessDialog` (FR-07, Q4, Q6).
  - If authorized → launches coroutine on `Dispatchers.IO` to stage via `ProtectedFileStagingManager`; starts a 300 ms timer (or immediately if `size > 5 MB`) to show `dialog_protected_staging_progress(_tv).xml` with Cancel button (Q1); on completion launches `FileViewerRouter.openFile(...)` with `EXTRA_PROTECTED_ORIGINAL_PATH`, `EXTRA_PROTECTED_BACKEND`, and `EXTRA_PROTECTED_STAGED_PATH`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/ProtectedAccessDialog.kt` — Actionable Permission Guidance & Save-Error Glass Dialogs
- **What:** `UFMStandard` glass dialogs (`bg_dialog_glass`, `R.style.UFM_Dialog`, transparent window, embedded buttons, TV `primaryButton.requestFocus()`, 3-state TV focus compliance) for:
  1. `showPermissionGuidance(activity, path, reason)` — explains missing/stopped/revoked Elevated Access, SAF (hidden on Android 14+ for `Android/data` to avoid infinite SAF loops), or Root; primary button opens `ElevatedAccessActivity`, secondary opens SAF/Root when applicable, plus Dismiss (Q4, Q6).
  2. `showSaveBackError(activity, fileName, errorMessage, onRetry, onReauthorize, onSaveAs)` — 3-option recovery dialog for `TextViewerActivity` save-back failures (Q5).

### New Layout XML Pairs (Mobile + TV `UFMStandard`)
- `app/src/main/res/layout/dialog_protected_access.xml` & `dialog_protected_access_tv.xml` — Permission guidance glass dialog (hero shield icon, title, clear explanation, stacked buttons on mobile / `selector_tv_button_yellow` + `selector_tv_button` with `tv_button_text_selector` on TV `650dp`).
- `app/src/main/res/layout/dialog_protected_staging_progress.xml` & `dialog_protected_staging_progress_tv.xml` — Cancellable glass progress dialog (progress bar, filename, transferred/total bytes, Cancel button following `dialog_connecting_progress(_tv).xml` conventions).
- `app/src/main/res/layout/dialog_protected_save_error.xml` & `dialog_protected_save_error_tv.xml` — 3-action save failure dialog (*Retry*, *Re-authorize Access*, *Save As*, *Cancel*) keeping unsaved edits intact.

### New Unit Test Files
- `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/ProtectedStagingPolicyTest.kt` — Plain-JVM JUnit 4 tests for 100 MB safety margin, >5 MB immediate progress threshold, 24 h TTL eviction, 250 MB LRU eviction, and never-evict-modified guarantee.
- `app/src/test/java/za/kilowatch/ultimatefilemanager/network/LocalAdbDiscoveryFilterTest.kt` — Plain-JVM JUnit 4 tests for local-device IP filtering (accepts loopback & local interface IPs, rejects foreign LAN IPs).

---

## Files to Modify

### `app/src/main/AndroidManifest.xml`
- **What:** Register `LocalAdbPairingService` (`android:exported="false"`, `android:foregroundServiceType="connectedDevice"`) and `LocalAdbPairingReceiver` (`android:exported="false"`). All required permissions (`POST_NOTIFICATIONS`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `CHANGE_WIFI_MULTICAST_STATE`, `ACCESS_LOCAL_NETWORK`) are already declared.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedManager.kt`
- **What:** Add `UFM_BUILTIN` as the **1st** enum entry (above `PORTER`, `SHIZUKU`, `SHEVERY`) with `isRecommended = true`, and change `PORTER.isRecommended` to `false` (FR-10, Q8). Mark `isBuiltIn: Boolean = false` (`true` for `UFM_BUILTIN`) and `minApiLevel: Int = 0` (`30` for `UFM_BUILTIN`, Q10).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessState.kt`
- **What:** Add `NOT_PAIRED` and `SEARCHING_PAIRING` to `ServiceState` (lines 8–34) to accurately represent UFM Built-in's lifecycle states.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessProbe.kt`
- **What:** Extend `ElevatedAccessProbe` interface with `supportsLocalAdb(): Boolean` (`Build.VERSION.SDK_INT >= 30`), `isLocalAdbPaired(): Boolean`, `isLocalAdbConnected(): Boolean`, `isLocalAdbPairingActive(): Boolean`, and `isManagerPrefEnabled(manager: ElevatedManager): Boolean`. Implement in `SystemElevatedAccessProbe` delegating to `LocalElevatedAdbManager` and `ElevatedAccessPreferenceManager`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessResolver.kt`
- **What:**
  - Filter out `UFM_BUILTIN` when `!probe.supportsLocalAdb()` (API < 30, Q10).
  - Resolve `UFM_BUILTIN` state (`NOT_PAIRED`, `SEARCHING_PAIRING`, `NOT_RUNNING` when Wireless Debugging is off, `CONNECTED`) and set `isActiveBackend = true` on `UFM_BUILTIN` first when connected & enabled (FR-10).
  - Keep `ElevatedAccessResolver` 100% pure Kotlin with zero `android.util.Log` calls.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessRenderer.kt` & `ElevatedAccessActivity.kt`
- **What:**
  - Render `UFM_BUILTIN` card (Mobile & TV):
    - `NOT_PAIRED`: Primary button **"Pair Wireless Debugging"** → on Mobile checks `POST_NOTIFICATIONS` (API 33+), starts `LocalAdbPairingService`, and opens `Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS`; on TV launches `AdbPairingTvActivity` in local-pairing mode (FR-11, FR-12).
    - `SEARCHING_PAIRING`: Shows *"Searching for pairing service…"* + **"Cancel Pairing"** button.
    - `NOT_RUNNING` (paired, Wireless Debugging off): Shows *"Wireless Debugging Off"* + **"Reconnect"** and **"Open Wireless Debugging"** actions + **"Forget / Re-pair"** (Q12).
    - `CONNECTED`: Shows *"Connected (Local Wireless ADB)"*, enabled toggle (`switchAppAccess`), and **"Forget / Re-pair"** action (Q12).
  - Collect `LocalElevatedAdbManager.state` alongside `Porter.connection` in `ElevatedAccessActivity.onCreate()` under `repeatOnLifecycle(STARTED)` to refresh UI live when pairing completes.
  - Ensure `heroManagerFor(state)` prioritizes `UFM_BUILTIN` when `CONNECTED`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ElevatedAccessPreferenceManager.kt` & `SettingsBackupManager.kt`
- **What:**
  - Make `PREFS_NAME = "elevated_access_preferences"` `internal const val` (line 13) and add `isLocalAdbPaired` / `setLocalAdbPaired` helpers (excluded from backup or kept in separate device-local key so backup only carries enabled/disabled toggles per Q12).
  - Register `"elevated_access_preferences"` in `SettingsBackupManager.kt` (`getAvailableBackupItems()` around line 249 and `prefsMapping` in `parseBackupContent()` around line 615) + add `backup_pref_elevated_access` string in `strings.xml`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/AdbPairingTvActivity.kt` & `AdbPairingActivity.kt`
- **What:**
  - Fix the existing same-port bug (`AdbPairingTvActivity.kt:272-278`, `AdbPairingActivity.kt:284-290`) where `connect()` reused the ephemeral pairing port: after `pair()` succeeds, resolve `_adb-tls-connect._tcp` via `LocalAdbDiscovery` and connect on the connect port.
  - In `AdbPairingTvActivity.kt`, support `EXTRA_LOCAL_ELEVATED_MODE = true`: auto-discover local `_adb-tls-pairing._tcp` to pre-fill host/port, allow D-pad 6-digit PIN entry, mark `LocalElevatedAdbManager` paired on success, and finish cleanly back to `ElevatedAccessActivity`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/ShizukuShellWrapper.kt`
- **What:**
  - Integrate `LocalElevatedAdbManager` as **1st-priority backend** in `isAuthorized(context)`, `canUseShizukuForPath(path)`, and `runCommand(cmd)` when API ≥ 30, `UFM_BUILTIN` is enabled, and local ADB is connected.
  - Add `copyToLocalFile(srcPath, destFile, onProgress)` and `writeFromLocalFile(srcFile, destPath)` supporting both `LocalElevatedAdbManager` (direct `exec:` binary streaming) and Porter/Shizuku (`cp` / atomic temp-file `mv -f`).
  - Fix `listFiles(path)` (`lines 397, 413`) to test directory symlinks (`[ -d "$f" ]` / `stat -L`) so symlinked folders are flagged `isDir = true`.
  - Fix `resolvePrimaryPrefix()` (`lines 248-265`) to probe `Android/data` readability (e.g., `ls "$cand/Android/data" >/dev/null 2>&1`) instead of only `test -d "$cand/Android"`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/UfmFileProvider.kt`
- **What:**
  - Intercept `/external/Android/data/...`, `/external/Android/obb/...`, and `/protected_staging/...` in `openFile()` (`lines 33-84`) and `query()` (`lines 108-226`) alongside `/root/` and `/root_staging/`.
  - Stage via `ProtectedFileStagingManager` on `openFile()` and trigger `ProtectedFileStagingManager.syncBackAsync()` in `ParcelFileDescriptor.OnCloseListener`.
  - Avoid synchronously staging full large files inside `query()` (return metadata/size from `ProtectedFileStagingManager.getStagedOrOriginalSize()`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/FileViewerRouter.kt`
- **What:**
  - Add intent extras: `EXTRA_PROTECTED_ORIGINAL_PATH`, `EXTRA_PROTECTED_BACKEND`, `EXTRA_PROTECTED_STAGED_PATH`.
  - Propagate these extras in `openInBuiltInViewer()` (`lines 296-362`) and `openInPlayer()` (`lines 373+`).
  - In `openWithExternalApp()` (`lines 848-904`), when opening a staged protected file, resolve URI via `UfmFileProvider` (with original filename preserved) so external apps get valid `READ`/`WRITE` access without `EACCES`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/TextViewerActivity.kt` (and Viewer Cleanup Hook)
- **What:**
  - Read `EXTRA_PROTECTED_ORIGINAL_PATH` and `EXTRA_PROTECTED_BACKEND` in `onCreate()` to display the original filename/path in the toolbar.
  - In `doSave()` (`lines 728-795`), when `protectedOriginalPath != null` (or `ShizukuShellWrapper.isProtectedPath`), write to the local staged file and atomically save back via `ProtectedFileStagingManager.saveBack(...)`.
  - On save-back failure, keep the editor open with unsaved edits intact and invoke `ProtectedAccessDialog.showSaveBackError(...)` offering **Retry**, **Re-authorize Access** (launches `ElevatedAccessActivity`), and **Save As** (opens folder picker / accessible save dialog) (Q5).
  - In `onDestroy()` (when `isFinishing`), call `ProtectedFileStagingManager.cleanupBuiltInViewerFile(this, protectedOriginalPath)` (Q2).
  - Add the same lightweight `onDestroy()` cleanup hook (`if (isFinishing) ProtectedFileStagingManager.cleanupBuiltInViewerFile(...)`) in `ImageViewerActivity`, `PdfViewerActivity`, `UFMPlayerActivity`, `ZipViewerActivity`, `SevenZipViewerActivity`, `SpreadsheetViewerActivity`, `PresentationViewerActivity`, and `EpubViewerActivity`.

### All 6 Browser / Entry-Point Files
1. `FileBrowserActivity.kt`:
   - Route `openFile()` (`lines 6171-6203`) through `ProtectedFileOpener.openFile(...)`.
   - Fix keyboard `onOpen()` (`lines 2520-2525`) to check `ShizukuFile`/`RootFile`/`SafFile` or `ShizukuShellWrapper.isDirectory()` instead of raw `File(path).isDirectory`.
   - Fix `EXTRA_INITIAL_PATH` (`lines 658-659`) and Go-To-Path (`lines 8101-8112`) to support `ShizukuShellWrapper.exists()` and `RootShellWrapper.exists()`.
   - Update `onResume()` (`line 810`) to call `ProtectedFileStagingManager.syncAllPendingAsync(this)`.
   - Fix unformatted `R.string.unable_to_open_file_emessage` (`line 6201`).
2. `FileBrowserFragment.kt`:
   - Route `openFile()` (`lines 3697-3713`) through `ProtectedFileOpener.openFile(...)` (using `requireActivity()` / Fragment-safe callbacks — zero concrete Activity casts!).
   - Fix keyboard `onOpen()` (`lines 1180-1185`) for protected/root directories.
   - Update `onResume()` (`line 627`) to call `ProtectedFileStagingManager.syncAllPendingAsync(ctx)`.
3. `SearchActivity.kt`:
   - Route `openFile()` (`lines 2271-2299`) through `ProtectedFileOpener.openFile(...)`, update `onResume()` (`line 226`) to `ProtectedFileStagingManager.syncAllPendingAsync(this)`, and fix unformatted `unable_to_open_file_emessage` (`line 2297`).
4. `StorageAnalyzerActivity.kt`:
   - Route `openLargeFile()` (`lines 1108-1132`) through `ProtectedFileOpener.openFile(...)`, add `ProtectedFileStagingManager.syncAllPendingAsync(this)` in `onResume()` (`lines 213-225`), and fix unformatted `unable_to_open_file_emessage` (`line 1130`).
5. `CategoryFilesActivity.kt`:
   - Route `openFile()` (`lines 189-211`) through `ProtectedFileOpener.openFile(...)`, override `onResume()` to call `ProtectedFileStagingManager.syncAllPendingAsync(this)`, and fix unformatted `unable_to_open_file_emessage` (`line 209`).
6. `StorageBrowserActivity.kt`:
   - Route Favorites file open (`lines 3631-3660`) through `ProtectedFileOpener.openFile(...)`, add `ProtectedFileStagingManager.syncAllPendingAsync(this)` in `onResume()` (`lines 1482-1525`), and fix unformatted `unable_to_open_file_emessage` (`line 3655`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt`
- **What:** In `purgeOldCacheFiles()` (`lines 780-797`), exclude `root_staging` and `protected_staging` directories from the 1-hour startup wipe so unsynced external-editor edits are never destroyed (Q2).

### `app/src/main/res/values/strings.xml` (and Translation Verification)
- **What:** Add new English strings for UFM Built-in Elevated Access, Wireless Debugging pairing notifications, `ProtectedAccessDialog`, staging progress, save-back error recovery, and `backup_pref_elevated_access`.
- **Rule compliance:** If any existing English string is modified, delete that key from all `app/src/main/res/values-*/strings.xml` files (`.agents/AGENTS.md`). Run `python -u translate_strings.py verify` after adding new strings.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessResolverTest.kt`
- **What:** Update `FakeProbe` for the new `ElevatedAccessProbe` methods and add unit tests covering `UFM_BUILTIN` 1st-position ordering, `isRecommended = true` on `UFM_BUILTIN` (and `false` on `PORTER`), hiding `UFM_BUILTIN` on API < 30 (`supportsLocalAdb = false`), `NOT_PAIRED`/`SEARCHING_PAIRING`/`CONNECTED` transitions, and `UFM_BUILTIN` priority over Porter/Shizuku/Shevery.

---

## Data Model

### `ElevatedManager` Enum (Updated Display Order)
```kotlin
enum class ElevatedManager(
    val packageName: String,
    val permission: String,
    @StringRes val titleRes: Int,
    @StringRes val descriptionRes: Int,
    @DrawableRes val brandIconRes: Int,
    @StringRes val downloadLabelRes: Int,
    val isRecommended: Boolean = false,
    val isBuiltIn: Boolean = false,
    val minApiLevel: Int = 0
) {
    UFM_BUILTIN(..., isRecommended = true, isBuiltIn = true, minApiLevel = 30),
    PORTER(..., isRecommended = false),
    SHIZUKU(...),
    SHEVERY(...)
}
```

### `ProtectedFileStagingManager.StagedMeta` (`.meta.json`)
```json
{
  "originalPath": "/storage/emulated/0/Android/data/com.example/files/config.json",
  "stagedPath": "/data/user/0/.../cache/protected_staging/<hash>/config.json",
  "backend": "UFM_BUILTIN",
  "safUri": null,
  "octalMode": "660",
  "owner": "10245",
  "group": "1078",
  "selinuxContext": "",
  "originalLastModified": 1733560000000,
  "originalSize": 4096,
  "stagedInitialHash": "<sha256>",
  "stagedInitialMtime": 1733560012000,
  "stagedInitialSize": 4096,
  "isBuiltInViewer": true
}
```

### SharedPreferences
- `"elevated_access_preferences"` (registered in `SettingsBackupManager.kt`):
  - `elevated_manager_enabled_UFM_BUILTIN` (`Boolean`, default `true`)
  - `elevated_manager_enabled_PORTER` / `SHIZUKU` / `SHEVERY` (existing)
- `"local_adb_device_state"` (device-local, NOT backed up):
  - `local_adb_paired` (`Boolean`, default `false`)
  - `local_adb_last_connect_port` (`Int`, default `-1`)
- `"adb_keys_secure"` (existing `EncryptedSharedPreferences`, device-local, NOT backed up).

---

## Dependencies
- **No new third-party dependencies required.** Uses existing:
  - `com.github.MuntashirAkon:libadb-android:3.1.1` (TLS-ADB pairing & `exec:` streams)
  - `androidx.security:security-crypto` (`EncryptedSharedPreferences`)
  - Android Framework `NsdManager`, `WifiManager.MulticastLock`, `NotificationCompat`, `RemoteInput`

---

## Test Plan

### Automated Unit Tests
- Run `./gradlew testGoogleDebugUnitTest`:
  1. `ElevatedAccessResolverTest` — verifies `UFM_BUILTIN` ordering (1st), `isRecommended` badge move, API < 30 hiding, `NOT_PAIRED`/`SEARCHING_PAIRING`/`CONNECTED` states, and priority over Porter/Shizuku/Shevery.
  2. `ProtectedStagingPolicyTest` — verifies 100 MB free-space margin, >5 MB immediate progress threshold, 24 h TTL + 250 MB LRU eviction, and never-evict-modified protection.
  3. `LocalAdbDiscoveryFilterTest` — verifies loopback & local interface IP acceptance and foreign LAN IP rejection.
  4. `ShizukuShellWrapperTest` — verifies backend delegation and symlink directory parsing.

### Build Verification
- `./gradlew assembleGoogleDebug assembleFossDebug` (verifies all flavour resources compile cleanly with zero missing strings or overrides).
- `python -u translate_strings.py verify` (verifies all new English strings).

### Manual Verification (Mobile & Android TV)
1. **UFM Built-in Pairing (Mobile Android 11+):** Open Elevated Access → verify **UFM Built-in** is 1st with *Recommended* badge → tap *Pair Wireless Debugging* → open Developer Options → tap *Pair device with pairing code* → verify notification updates automatically with Direct Reply input → enter 6-digit code in notification shade → verify pairing succeeds and card transitions to *Connected*.
2. **UFM Built-in Pairing (Android TV):** Verify D-pad navigation & 3-state focus (Focused yellow + dark text, Selected accent border, Unfocused frosted glass + white text, Colorblind Palette) on Elevated Access and TV pairing screen.
3. **Subfolder & File Opening (`Android/data`, `Android/obb`, `/data`):** Browse nested subfolders (tap + keyboard/D-pad), open text/JSON, image, video, PDF, and ZIP files in built-in viewers and in external apps (default + Open With) across Standalone, Tabbed, Twin Window, Search, Storage Analyzer, and Categories — zero `EACCES` errors.
4. **Edit, Save-Back & Failure Recovery:** Edit a file inside `Android/data` in `TextViewerActivity` and save → reload to verify persistence. Stop Wireless Debugging mid-edit → tap Save → verify unsaved edits stay intact and 3-option dialog (*Retry*, *Re-authorize Access*, *Save As*) appears. Edit a file in an external editor (e.g., QuickEdit) → return to UFM → verify automatic sync-back on resume.
5. **Large File Progress & Cleanup:** Open a >5 MB file → verify cancellable glass progress dialog appears and Cancel cleans up partial file. Close built-in viewer → verify staged file is cleaned up immediately.
6. **Unauthorized / Revoked Guidance:** Turn off Wireless Debugging and Porter/Shizuku → tap a protected file → verify `ProtectedAccessDialog` appears (not raw `EACCES` or `%1$s`). Enter an inaccessible protected folder → verify existing inline Protected Folder card appears.

---

## Risks & Mitigations
- **Android 14+ Background FGS Start Restrictions** → Always start `LocalAdbPairingService` while `ElevatedAccessActivity` is in the foreground *before* launching `Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS`.
- **Android 12+ `RemoteInput` PendingIntent Crash** → Explicitly use `PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT` on the Direct Reply `PendingIntent` with an explicit `ComponentName` intent (`LocalAdbPairingReceiver`).
- **Wireless Debugging Resets After Reboot / Wi-Fi Off** → Show clear *"Wireless Debugging Off"* state with *"Reconnect"* and *"Open Wireless Debugging"* shortcuts instead of failing with `EACCES`.
- **Large File Staging Exhausting Storage** → Enforce `availableBytes >= fileSize + 100 MB` via `ProtectedStagingPolicy` before starting transfer, and delete partial staged files on cancellation or I/O error.
- **Unsynced External-Editor Edits Wiped by Startup Cache Purge** → Exclude `protected_staging` and `root_staging` from `UfmApplication.purgeOldCacheFiles()`, and never evict `isModified == true` entries during TTL/LRU cleanup.
- **Plain-JUnit `android.util.Log` Crash** → Keep `ElevatedAccessResolver`, `ProtectedStagingPolicy`, and `LocalAdbDiscovery` IP-filter helpers free of `android.util.Log`.
