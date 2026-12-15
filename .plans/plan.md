# Implementation Plan: Phone-to-TV Connection Status Synchronization & File Transfer Integrity

## Goals
Satisfy every requirement in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and every confirmed constraint in [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
1. **Accurate Bidirectional Connection Status (FR-01, FR-02):** Paired phones on Android TV remain shown as **Connected** (button says **Disconnect** with green icon + **"Connected"** status label next to IP) as long as they are not manually disconnected, even when UFM's UI is closed on TV; disconnecting from either side cleanly updates both devices to **Connect** (disconnected) with red icon.
2. **Byte-for-Byte Transfer Integrity Without Temp Files on TV (FR-03 – FR-06, NFR-01, NFR-04):** Eliminate all causes of file truncation/corruption on **Phone → TV** and **TV → Phone** copies, moves, and opens/streams across Standalone, Tabbed, and Twin Window browsers — streaming directly to destination without creating `.ufm_tmp` or duplicate staging files on low-storage Android TVs, enforcing exact byte-count verification on both server and client, and deleting incomplete files on failure without ever deleting a Move source.
3. **Preserve Strict Security (FR-07, NFR-02):** Keep AndroidKeyStore ECDSA TLS certificate pinning (`LanHttpsClient`), Bearer token auth (`PairingServer`), and path validation (`isPathAllowed`) fully intact; fix `saf://` path handling without weakening sandbox rules.
4. **Android TV D-Pad Focus & Contrast Compliance (FR-09):** Fix TV row/button focus contrast, `app:backgroundTint="@null"`, `ColorblindPalette` status tints, and selected/connected visual states on `item_paired_device_tv.xml` + `PairedDeviceAdapter.kt`.
5. **Cross-Flavour Parity (NFR-05):** Consistent across Google Play, Amazon, and FOSS (verified zero flavour overrides in `app/src/foss/res/` and `app/src/tv/res/`).

---

## Root Cause Analysis (Verified Against Codebase)

### Part A — Why TV Shows "Connect" Instead of "Connected"
1. **TV never stores the phone's `certFingerprint`**, and `PairingManager.pingOrRediscoverDevice()` (`PairingManager.kt:479-485`) unconditionally returns `Pair(false, device)` when `device.certFingerprint.isNullOrBlank()`. Furthermore, phones connect as clients and do not run `TvServerForegroundService`.
2. **Both TV entry points call `pingOrRediscoverDevice()` on paired phones:**
   - `DevicePairingActivity.refreshList()` (`DevicePairingActivity.kt:152-183`) runs on every `onResume()` and every `PAIRING_UPDATED` broadcast (including immediately after `/pair` and `/status`), flipping `phone.isConnected` from `true` → `false`.
   - `StorageBrowserActivity.onResume()` (`StorageBrowserActivity.kt:1541-1576`) also pings every paired device without checking `if (device.isTv)`, wiping `phone.isConnected = false` on TV home screen resume.
3. **Why Phone can still browse TV storage:** `PairingServer.isDeviceAuthorized()` (`PairingServer.kt:670`) checks only `device.manuallyDisconnected`, not `device.isConnected`.
4. **Inverted return value in `PairingManager.connectToDevice()` (`PairingManager.kt:423`):** Returns `connect` instead of `!connect` when the remote POST fails, silently hiding failed connects and showing an error Toast on local disconnects.
5. **Missing status label & TV focus bugs (`PairedDeviceAdapter.kt`, `item_paired_device_tv.xml`):** `txtStatus` displays only `lastIp` (omitting `R.string.paired_status_connected` / `paired_status_disconnected`), overwrites `selector_tv_btn_secondary_text` with a static color on TV (`PairedDeviceAdapter.kt:66-68`), `btnConnect` lacks `app:backgroundTint="@null"`, `btnEditName` uses static tint, `btnDelete` uses yellow focus selector instead of `selector_tv_button_danger`, and icon tints are hardcoded hex instead of `ColorblindPalette`.

### Part B — Why Phone-to-TV File Copies Get Corrupted
1. **5-second `NanoHTTPD.SOCKET_READ_TIMEOUT` (`PairingServer.kt:170`):** `start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)` sets `socket.setSoTimeout(5000)` on every client socket. Any >5 s stall during Wi-Fi jitter or slow TV eMMC/USB/SAF writeback aborts `handleTvWrite()` mid-stream.
2. **Silent truncation in `PairingServer.handleTvWrite()` (`PairingServer.kt:940-956`):**
   - Never verifies `totalRead == lenHeader`! When EOF (`-1`) arrives early on a dropped/aborted upload, `handleTvWrite()` exits cleanly and returns **`200 OK {"success":true}`** with a truncated file on disk.
   - Missing `Content-Length` (or `Transfer-Encoding: chunked`) falls into the `else` branch and writes raw chunked hex framing into the file (NanoHTTPD 2.3.1 does not de-chunk request bodies).
   - Never calls `file.parentFile?.mkdirs()`, never flushes/syncs (`out.flush()` / `fd.sync()`), and on error/truncation leaves the partial file on disk.
   - `isPathAllowed(file.absolutePath)` (`PairingServer.kt:850, 893, 921`) mangles `saf://` paths into `/saf:/...`.
3. **Unconditional self-rename bug (`TransferConflictHelper.kt:597-601`):** `CacheCopyPreferenceManager.isEnabled(ctx)` defaults to `false` (`tmpPath == destPath`), yet line 601 ALWAYS calls `TvShareClient.rename(share, destPath, destPath)` without guarding `if (useTmp)`. On SAF-backed TV storage, `SafTreeManager.rename` fails on same-path rename and falls back to opening the **same file** with `"wt"` (truncating it to 0 bytes!) and deleting it.
4. **No exact byte-count verification (`FileTransferGuard.kt`, `TransferConflictHelper.kt`, `PairingServer.handleTvRead`):**
   - `FileTransferGuard.guardedCopy()` (`FileTransferGuard.kt:64`) & `requireSourceSafeToDelete()` (`L99`) only check `destSize > 0` instead of `destSize == sourceSize` (so a 1 GB file truncated to 4 KB passes and Move deletes the source!).
   - `TransferConflictHelper.verifyRemoteWriteSize()` (`L1751`) skips `ShareType.TV`.
   - `PairingServer.handleTvRead()` (`L901, 910`) uses `newChunkedResponse` without `Content-Length`, preventing clients from detecting premature EOF.
5. **Unwanted `.ufm_tmp` / duplicate staging files on TV:**
   - `TransferConflictHelper.uploadLocalToNetworkAtomic` (`L554-556`), `TabbedBrowserActivity` (`L2165-2195`), and `TwinWindowActivity` (`L2381-2449`) write `$finalPath.ufm_tmp` on TV (requiring 2× TV storage and leaking `.ufm_tmp` on failure in Tabbed/Twin Window).
   - `TransferConflictHelper.copyNetworkFileToNetwork` (`L1477-1488`) buffers the full file to `cacheDir/ufm_nettv_*.tmp` even when `source.size >= 0`.
6. **`TvShareClient` connection leaks, missing `onProgress`, and bad `totalSize` callers:**
   - `TvShareClient.openInputStream()` (`L193-213`) returns raw `connection.inputStream` without disconnecting `HttpsURLConnection` on `close()` or on pre-response exception.
   - `TvShareClient.uploadStream()` (`L220-244`) lacks `try/finally { connection.disconnect() }`, lacks `onProgress`, lacks `totalSize >= 0` guard, and doesn't verify `bytesCopied == totalSize`.
   - `ShareReceiverActivity.kt:506` and `SafFileTransferManager.kt:419` can pass `totalSize <= 0` (`-1L` / `0L`) to `setFixedLengthStreamingMode`.
7. **TV path leading `/` stripped & swallowed download errors:**
   - `NetworkBrowserActivity.kt:5287, 5342-5349`, `NetworkBrowserFragment.kt:2516-2523, 2574-2581`, and `MediaOperationWorker.kt:464` call `trimStart('/')` on TV paths, causing `403 Forbidden` on `PairingServer.isPathAllowed`.
   - `TwinWindowActivity.kt:2003-2006` swallows TV→Local download exceptions without calling `outcomeTracker.recordFailure`.

---

## Architecture Overview
- **Asymmetric Connection State Model (Server-Side TV vs Client-Side Mobile):**
  - On **Mobile** (client connecting to TVs): continue probing `device.isTv` targets with `pingOrRediscoverDevice()` (pinned TLS + UDP rediscovery).
  - On **Android TV** (always-live `PairingServer` hosting paired phones): never TCP-ping non-TV client phones (`!device.isTv`). A paired phone is **Connected** whenever `!device.manuallyDisconnected` (including after `TvServerForegroundService` / `PairingServer.restoreConnectedDevices()` startup and when UFM's UI is closed). When a phone posts `/status`, `PairingServer.handleStatusRequest` updates `isConnected`/`manuallyDisconnected` and broadcasts `PAIRING_UPDATED`; when the TV user clicks **Disconnect**, the TV marks `manuallyDisconnected = true, isConnected = false` locally (so `isDeviceAuthorized` immediately blocks that phone) and best-effort notifies the phone; when the TV user clicks **Connect**, the TV clears `manuallyDisconnected = false, isConnected = true` locally so the phone is re-authorized immediately.
- **Direct Streaming Transfers (Zero Temp Files on TV) + Strict Byte-Count Verification:**
  - **Upload (Phone → TV):** `TvShareClient.uploadStream` enforces `totalSize >= 0`, streams via `CopyHelper.copy` with `onProgress`, verifies `bytesCopied == totalSize`, and disconnects in `finally`. `PairingServer.handleTvWrite` requires a valid `Content-Length >= 0` (rejecting raw chunked bodies with `411 Length Required`), uses a `60_000 ms` socket read timeout, creates parent dirs, streams directly to destination, calls `flush()` + `fd.sync()`, and verifies `totalRead == lenHeader`. On any truncation or exception, `handleTvWrite` deletes the incomplete file (when newly written) and returns `400`/`500` — NEVER `200 OK`.
  - **Download (TV → Phone):** `PairingServer.handleTvRead` returns `newFixedLengthResponse(OK, "application/octet-stream", fis, file.length())` for local files (and known-length SAF files when size >= 0, falling back to chunked only when SAF size is unknown), and sets `Accept-Ranges: bytes` / supports `Range` requests if needed for streaming. `TvShareClient.openInputStream` wraps `connection.inputStream` in a `FilterInputStream` that calls `connection.disconnect()` on `close()`.
  - **Exact-Size Guard (`FileTransferGuard` & `TransferConflictHelper`):** Enhance `FileTransferGuard` with exact-size matching (`destSize == sourceSize` when `sourceSize > 0`, allowing `destSize == 0` only when `sourceSize == 0`), enable `verifyRemoteWriteSize` for `ShareType.TV`, exclude `ShareType.TV` from `.ufm_tmp` across `TransferConflictHelper`, `TabbedBrowserActivity`, and `TwinWindowActivity`, and stream `copyNetworkFileToNetwork` directly to TV when `source.size >= 0`.

---

## Files to Create
### `app/src/test/java/za/kilowatch/ultimatefilemanager/network/TvPairingAndTransferTest.kt` — Unit & Loopback Integration Tests
- **What:** Plain-JUnit + Robolectric / loopback `PairingServer` tests covering:
  1. `PairingServer.handleTvWrite` exact-length upload succeeds and matches SHA-256; truncated upload (client closes early) returns non-200 and deletes the partial file; missing `Content-Length` returns `411`.
  2. `PairingServer.handleTvRead` returns exact `Content-Length` and full byte-for-byte payload for 0-byte, small, and multi-MB files.
  3. `PairingServer.handleTvRename` same-path no-op returns `200 OK` without corrupting file; `isPathAllowed` accepts `saf://` paths and blocks app `dataDir`.
  4. `PairingServer.isDeviceAuthorized` blocks unpaired/wrong-token/`manuallyDisconnected` devices while allowing paired authenticated devices.
  5. `PairingManager.connectToDevice` returns `false` on failed connect and `true` on local disconnect (fixing inverted `!connect`).
  6. `FileTransferGuard.guardedCopy` and `requireSourceSafeToDelete` reject truncated files (`destSize < sourceSize`) and only pass on exact byte match (`destSize == sourceSize`).

---

## Files to Modify

### 1. Connection Status & Pairing Lifecycle
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/DevicePairingActivity.kt`
- **What:** Stop TV from pinging non-TV client phones in `refreshList()` (`L152-183`).
- **Key details:**
  - Filter ping targets to `devices.filter { !it.manuallyDisconnected && (it.isTv || !isTvMode) }` (or specifically: on TV mode, never call `pingOrRediscoverDevice` on paired devices where `!device.isTv`; instead ensure `!device.manuallyDisconnected` devices have `isConnected == true`).
  - Keep parallel `pingOrRediscoverDevice` intact on Mobile for TV targets (`device.isTv`).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`
- **What:** Stop TV home screen `onResume()` (`L1541-1576`) from pinging paired phones and clobbering `isConnected`.
- **Key details:**
  - Inside the `for (device in devices)` loop (`L1548`), if `isTv && !device.isTv`, do NOT call `pingOrRediscoverDevice`; honor `!device.manuallyDisconnected` as connected.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingManager.kt`
- **What:** Fix inverted return value in `connectToDevice()` (`L423`) and support TV-side local connect/disconnect cleanly.
- **Key details:**
  - Fix `L423` from `return connect` to `return !connect` (false for failed connect to an unreachable TV; true for disconnect which always succeeds locally).
  - When the local device is TV (`DeviceUtils.isTvDevice(context)`) and target is a paired phone (`!device.isTv`):
    - On `connect == true`: immediately set `device.manuallyDisconnected = false; device.isConnected = true; addOrUpdateDevice(device)` and return `true` (best-effort notify phone if reachable, without failing if phone isn't listening on 8085).
    - On `connect == false`: eagerly persist `device.manuallyDisconnected = true; device.isConnected = false`, best-effort notify phone, and return `true`.
  - Keep `pingOrRediscoverDevice()` strict cert-pinning check intact for TV targets (`L483, L503`).

### 2. Device Pairing UI & Android TV Focus Compliance
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/PairedDeviceAdapter.kt`
- **What:** Display `"Connected"` / `"Disconnected"` status text next to IP, preserve TV focus color selectors, and use `ColorblindPalette` status colors.
- **Key details:**
  - `L51`: Format `txtStatus.text` using existing localized `R.string.paired_status_connected` / `R.string.paired_status_disconnected`: e.g., if `ip.isNotEmpty()` → `"$ip · $statusText"` else `statusText`.
  - `L59-64`: Replace hardcoded `#4ADE80` / `#EF5350` with `ColorblindPalette.statusSuccess(ctx)` and `ColorblindPalette.statusError(ctx)`.
  - `L66-68`: Do NOT overwrite `txtStatus.setTextColor(...)` when `isTvLayout == true` so `@color/selector_tv_btn_secondary_text` works on yellow TV row focus!
  - `L70-76`: Keep existing **Disconnect** (`R.string.disconnect`) / **Connect** (`R.string.connect`) button text; set `btnConnect.isSelected = device.isConnected` (and `itemView.isActivated = device.isConnected`) so TV connected state has a clear unfocused selected visual cue.

#### `app/src/main/res/layout/item_paired_device_tv.xml`
- **What:** Fix Android TV Focused / Selected / Unfocused contrast compliance (`FR-09`).
- **Key details:**
  - Add `xmlns:app="http://schemas.android.com/apk/res-auto"`.
  - `btnConnect` (`L74-85`): Add `app:backgroundTint="@null"`, use `@drawable/selector_tv_button` (supports Focused yellow+dark, Selected accent+2dp border+white, Unfocused frosted glass+border+white) and `@color/tv_button_text_selector`.
  - `btnEditName` (`L50-59`): Change `android:tint="@color/tv_text_secondary"` to `app:tint="@color/selector_tv_icon_tint_yellow"` and background `@drawable/selector_tv_button`.
  - `btnDelete` (`L87-95`): Use `android:background="@drawable/selector_tv_button_danger"` with `app:tint="@android:color/white"` (matching UFMStandard TV danger button standard).

### 3. Server-Side Transfer Integrity (`PairingServer.kt`)
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/PairingServer.kt`
- **What:** Eliminate silent upload truncation, 5s socket timeout aborts, chunked-read corruption, `saf://` path mangling, and self-rename bugs.
- **Key details:**
  - `L170`: Start NanoHTTPD with `60_000` ms socket read timeout (`start(60_000, false)`) instead of `NanoHTTPD.SOCKET_READ_TIMEOUT` (5000 ms).
  - `L850, 893, 921`: Pass raw `path` (not `File(path).absolutePath`) to `isPathAllowed(path)` so `saf://` paths aren't mangled into `/saf:/...`.
  - `L889-914` (`handleTvRead`): Return `newFixedLengthResponse(Response.Status.OK, "application/octet-stream", fis, file.length())` for local files so `Content-Length` is always sent (and for SAF files, query size via `SafTreeManager` and use `newFixedLengthResponse` when `size >= 0`, falling back to `newChunkedResponse` only when unknown).
  - `L916-957` (`handleTvWrite`):
    - Reject missing or negative `Content-Length` (or `Transfer-Encoding: chunked`) with `411 Length Required` (`Response.Status.LENGTH_REQUIRED`) so NanoHTTPD never writes raw chunked framing into a file.
    - Ensure `file.parentFile?.mkdirs()` for non-SAF files.
    - Use a 64 KB buffer (up from 8 KB) for faster LAN writes.
    - Track `totalRead`, call `out.flush()` and `(out as? FileOutputStream)?.fd?.sync()`.
    - Strictly verify `if (totalRead != lenHeader)` → close stream, delete the incomplete file (both local and SAF), and return `Response.Status.BAD_REQUEST` (`400`) with JSON `{"error":"Incomplete upload: expected $lenHeader bytes, received $totalRead"}`.
    - In `catch (e: Exception)` → delete the incomplete file (best-effort) and return `500`.
  - `L1019-1051` (`handleTvRename`): If `path == newPath`, return `200 OK {"success":true}` immediately (no-op, preventing `SafTreeManager` self-truncation).
  - `L658-691` (`isDeviceAuthorized`): Also update `device.lastIp` if changed and ensure `device.isConnected = true` when a valid authenticated request arrives from a non-manually-disconnected paired device.

### 4. Client-Side Transfer Integrity (`TvShareClient.kt`, `FileTransferGuard.kt`, `TransferConflictHelper.kt`)
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/TvShareClient.kt`
- **What:** Fix connection leaks, add `onProgress` and exact byte-count validation in `uploadStream`, and prevent `setFixedLengthStreamingMode` crashes.
- **Key details:**
  - `openInputStream()` (`L193-213`): Wrap `connection.inputStream` in a `FilterInputStream` whose `close()` closes the underlying stream AND calls `connection.disconnect()` in `finally`. Also wrap setup in `try/catch` to call `connection.disconnect()` if an exception occurs before returning the stream.
  - `uploadStream()` (`L220-244`):
    - Add optional `onProgress: ((bytesCopied: Long, totalBytes: Long) -> Unit)? = null` parameter (default `null`, source-compatible with all existing callers).
    - Validate `require(totalSize >= 0L) { "TV upload requires known non-negative totalSize, got $totalSize" }`.
    - Wrap entire request in `try { ... } finally { connection.disconnect() }`.
    - Capture `val copied = CopyHelper.copy(inputStream, out, totalSize, onProgress)` and verify `if (copied != totalSize) throw IOException("Upload truncated: sent $copied of $totalSize bytes")`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/util/FileTransferGuard.kt`
- **What:** Upgrade size verification from `destSize > 0` to exact byte-count verification (`destSize == sourceSize`).
- **Key details:**
  - `guardedCopy()` (`L41-77`): When `sourceSize > 0L`, require `destSize == sourceSize` (instead of `destSize > 0L`)! Keep `destSize >= 0L` when `sourceSize == 0L`. Log expected vs actual size on mismatch and trigger retry/failure.
  - `requireSourceSafeToDelete()` (`L94-108`): When `sourceSize > 0L`, require `destSize == sourceSize` before allowing Move to delete the source file!

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/util/TransferConflictHelper.kt`
- **What:** Remove `.ufm_tmp` / duplicate temp files on TV, remove unconditional self-rename bug, enable `verifyRemoteWriteSize` for `ShareType.TV`, and verify downloaded byte count on TV → Local.
- **Key details:**
  - `uploadLocalToNetworkAtomic()` (`L554-556, 597-601, 703-715`):
    - Exclude `ShareType.TV` from `useTmp`: `val useTmp = CacheCopyPreferenceManager.isEnabled(ctx) && ... && effectiveDestShare.type != ShareType.TV`.
    - In the `ShareType.TV` branch (`L597-601`): stream directly to `destPath` passing `onProgress`, and **remove** the unconditional `TvShareClient.rename(effectiveDestShare, tmpPath, destPath)`!
    - In `catch` (`L703-715`): when `effectiveDestShare.type == ShareType.TV`, clean up partial `destPath` via `TvShareClient.deleteFile(effectiveDestShare, destPath)` if write started and failed.
  - `copyNetworkFileToNetwork()` (`L1457-1514`):
    - When `dstShare.type == ShareType.TV` and `source.size >= 0L`: stream directly from `srcIn` to `TvShareClient.uploadStream(dstShare, dstPath, srcIn, source.size, onProgress)` **without** creating a `ufm_nettv_*.tmp` temp file! Only fall back to mobile local cache staging if `source.size < 0L` (unknown size).
    - On failure/truncation, best-effort delete partial `dstPath` on TV.
  - `downloadNetworkToLocalAtomic()` (`L796-1020`):
    - Verify `bytesCopied == srcFile.size` whenever `srcFile.size > 0L` (throwing `IOException` and discarding partial file on mismatch).
    - When running on Android TV itself (`DeviceUtils.isTvDevice(ctx)`), avoid creating duplicate `.ufm_tmp` when overwriting large files if free space is tight (or stream directly when TV local storage lacks 2× file size).
  - `verifyRemoteWriteSize()` (`L1746-1760`): Include `ShareType.TV` (`if (share.type != ShareType.SMB && share.type != ShareType.NFS && share.type != ShareType.TV) return`), checking `remoteSize == expectedSize`.

### 5. Browser Containers & Callers Parity
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt`
- **What:** Exclude `ShareType.TV` from `useTmp` (`L2165-2195`) so Net/TV → TV never writes `$finalPath.ufm_tmp` on TV; clean up partial `finalPath` in `catch`.
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt`
- **What:**
  - Exclude `ShareType.TV` from `useTmp` (`L2381-2449`) and clean up partial `finalPath` in `catch`.
  - Fix swallowed TV → Local error at `L2003-2006` to record failure in `outcomeTracker.recordFailure`.
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` & `NetworkBrowserFragment.kt`
- **What:** Preserve leading `/` on `ShareType.TV` paths in `mkdir` and `rename` (`NetworkBrowserActivity.kt:5287, 5342-5349`; `NetworkBrowserFragment.kt:2516-2523, 2574-2581`) so `PairingServer.isPathAllowed` does not return `403 Forbidden`.
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/media/MediaOperationWorker.kt`
- **What:** Preserve leading `/` on `ShareType.TV` paths in `stripSharePrefix` (`L464`) before `TvShareClient.mkdir`/`uploadStream`.
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/ShareReceiverActivity.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/SafFileTransferManager.kt`
- **What:** Guard unknown `totalSize < 0` (or `0` when content length is unknown) before calling `TvShareClient.uploadStream` (resolve size from `AssetFileDescriptor.length` or spool to mobile cache only when size is genuinely unknown) so `setFixedLengthStreamingMode` never throws `IllegalArgumentException` / `ProtocolException`.

---

## Data Model
- **No schema or SharedPreferences key changes.** Existing `PairedDevice` fields (`isConnected`, `manuallyDisconnected`, `lastIp`, `authToken`, `certFingerprint`) and `SecureTokenStore` remain 100% backward-compatible.
- **No new strings required** — `R.string.paired_status_connected` ("Connected") and `R.string.paired_status_disconnected` ("Disconnected") already exist in `app/src/main/res/values/strings.xml:1966-1967` and are already translated across all locales.

---

## Dependencies
- **No new third-party dependencies.** Uses existing `org.nanohttpd:nanohttpd:2.3.1`, `LanHttpsClient`, `CopyHelper`, and AndroidX/Material3 libraries.

---

## Test Plan
1. **Automated Unit & Loopback Tests (`./gradlew :app:testMobileFossDebugUnitTest`):**
   - Run new `TvPairingAndTransferTest` covering `PairingServer` upload/download/truncation/411/rename/auth, `PairingManager.connectToDevice`, and `FileTransferGuard` exact-size matching.
   - Run existing `TvConnectionFallbackTest` and `TransferPreflightTest` / `TruncatedFileScannerTest` to verify zero regressions.
   - Run `./gradlew :app:compileMobileFossDebugKotlin :app:compileMobileGoogleDebugKotlin` (or full debug assemble) to verify all flavours compile cleanly.
2. **Manual On-Device Verification (Phone + Android TV):**
   - Connect Phone → TV: confirm **both** Phone and TV Device Pairing screens show **Disconnect** button, green icon, and `"<IP> · Connected"` status; confirm TV stays connected after closing/reopening UFM and returning to TV Main Menu.
   - Disconnect on TV or Phone: confirm both devices update to **Connect** (red icon, `"Disconnected"`) and Phone can no longer browse TV storage until reconnected.
   - Copy & Move 0-byte, small image, APK, and large (>200 MB) video in both directions (**Phone → TV** and **TV → Phone**) across Standalone, Tabbed, and Twin Window; verify SHA-256 matches 100% and zero `.ufm_tmp` files are created on TV.
   - Test Rename, Mkdir, Delete, and Open/Stream on TV storage from Phone.
   - Verify Android TV D-pad focus (yellow highlight + dark text/icons), Selected/Connected unfocused state, and Unfocused readability on `DevicePairingActivity`.

---

## Risks & Mitigations
- **Risk:** Direct overwrite on TV without `.ufm_tmp` means if a user explicitly chooses **Overwrite** on an existing file and the network drops mid-transfer, the overwritten file is incomplete and removed.
  - **Mitigation:** User explicitly confirmed TVs lack storage for temp files; `handleTvWrite` deletes incomplete files on error/truncation and surfaces a clear transfer error, and **Move** never deletes the source file unless exact destination size matches `sourceSize`.
- **Risk:** Tightening `FileTransferGuard.guardedCopy` from `destSize > 0` to `destSize == sourceSize` could cause false failures for cloud providers that alter file size (e.g., Google Docs export) or text-encoding conversions.
  - **Mitigation:** Only enforce exact equality `destSize == sourceSize` when `sourceSize > 0L` and `destSize >= 0L`; if `verifyDestSize()` returns `-1L` (size unavailable on a provider), preserve existing fallback behavior rather than failing erroneously.
- **Risk:** Increasing `PairingServer` socket read timeout from 5s to 60s could hold worker threads longer on dead sockets.
  - **Mitigation:** `TvShareClient` sets `Connection: close` on every request and closes sockets cleanly in `finally`, so healthy connections close immediately; 60s only protects genuinely stalled large LAN transfers.
