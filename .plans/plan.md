# Implementation Plan: Fix DLNA Media Server Showing "No Content Found" on TVs (Issue #75)

## Goals
Resolve all root causes behind Smart TVs and DLNA clients discovering the UFM DLNA Media Server but showing "no content found" or failing to browse/stream, satisfying every requirement in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
- Reliable indexing, containment validation, and streaming across **all** selectable shared folder types (local storage, SAF / Android system file manager folders including 3-slash `saf:///...` URIs, and network/cloud shares).
- Full UPnP ContentDirectory:1 & DLNA DMS-1.50 compliance (`Browse`, `Search` by class/title, `GetSearchCapabilities`, `GetSortCapabilities`, `GetSystemUpdateID`, XML-escaped DIDL-Lite without XML prolog, accurate container `childCount`, valid DLNA protocolInfo/flags, `/icon.png`, GENA event stubs, proper SOAP HTTP headers/faults, and compliant SSDP responses).
- Bounded 5-second initial-scan readiness, monotonic `SystemUpdateID`, automatic live rescan on folder changes in DLNA Settings (with duplicate folder prevention + toast), and real-time indexing status + item count + manual **Rescan** button on the DLNA Host screen (Mobile & Android TV).
- Full Android TV D-pad focus & Colorblind Palette compliance on the DLNA Host screen via `TvFocusHelper`.
- Comprehensive plain-JUnit unit test coverage without `android.util.Log` crashes.

---

## Architecture Overview

```mermaid
flowchart TD
    Settings["DlnaServerSettingsActivity<br/>(Dedupe + save + trigger rescan)"] -->|"ACTION_RESCAN_DLNA"| Service["FileServerService<br/>(ServerState + live rescan)"]
    Host["DlnaHostActivity (Mobile & TV)<br/>(Status line + Rescan btn + TV focus)"] <-->|"LiveData: ServerState + DlnaScanState"| Service
    Service --> Server["UfmDlnaServer (Ktor Netty)<br/>(/description.xml, /icon.png, /cds/control, /cms/control, /media/{id})"]
    Server --> SSDP["DlnaSsdpEngine<br/>(Compliant ST + service NTs + full byebye)"]
    Server --> CDS["DlnaContentDirectory<br/>(Browse, Search, Capabilities, SystemUpdateID)"]
    Server --> CMS["DlnaConnectionManager<br/>(Output direction, PeerConnectionID, UPnPError)"]
    CDS --> Index["DlnaMediaIndex<br/>(awaitScan(5s), childCount, updateId, scanState)"]
    CDS --> Filter["DlnaSecurityFilter<br/>(URI-aware validatePath, fixed TokenBucket)"]
    CDS --> XML["DlnaXmlParser<br/>(Escaped DIDL-Lite, childCount, DLNA flags)"]
    Index --> Bridge["UfmFileSystemBridge<br/>(Local, SAF, SMB, FTP/SFTP/NFS, Cloud, WebDAV/iDrive e2)"]
    Server --> Bridge
    Bridge --> SAF["SafTreeManager<br/>(Fallback for saf:///abs/path)"]
```

### Key Architectural Decisions
1. **Safe Logging Helper for Pure-Logic DLNA Classes:** Introduce a tiny `DlnaLog` internal object (wrapping `android.util.Log` with a `try/catch (Throwable)` fallback to no-op/stderr when running under plain JUnit) so `DlnaContentDirectory`, `DlnaConnectionManager`, `DlnaXmlParser`, `DlnaSecurityFilter`, and `DlnaMediaIndex` can be thoroughly unit-tested in `app/src/test` without enabling `isReturnDefaultValues = true` (per `.claude/memory/android_util_log_breaks_plain_junit.md`).
2. **URI-Aware Containment Validation (`DlnaSecurityFilter.validatePath`):**
   - For `file://` URIs and bare local paths: strip `file://`, URL-decode percent escapes, resolve `File(path).canonicalPath` on both requested path and allowed roots (preserving real symlink-escape protection), and check boundary containment (`canonical == root || canonical.startsWith(root + separator)`).
   - For virtual URI schemes (`saf://`, `smb://`, `ftp://`, `sftp://`, `nfs://`, `tv://`, `gdrive://`, `onedrive://`, `dropbox://`, `s3://`, `idrive-e2://`, `webdav://`): parse `(scheme, authority, normalizedPath)` with percent-decoding and `..` rejection/clamping, require exact `scheme` + `authority` match against an allowed root, and check path-segment boundary containment. Never call `File(...).canonicalPath` on non-`file://` URIs.
3. **SAF 3-Slash URI Fallback (`SafTreeManager.resolveTreeAndDocId`):**
   - When a URI starts with `saf://` and `locationId` is empty (e.g. `saf:///storage/emulated/0/Movies`, produced by `FileBrowserActivity.kt:1307` when a persisted tree permission exists outside `SafLocationRepository`), strip `saf://` to obtain `/storage/emulated/0/Movies` and fall through to `findMatchingTreeEntry(context, strippedPath)` instead of immediately returning `null`.
4. **Standards-Compliant DIDL-Lite & ContentDirectory:1:**
   - Remove `<![CDATA[...]]>` from `<Result>` and XML-entity-escape the DIDL-Lite string (`&lt;DIDL-Lite...&gt;`).
   - Remove `<?xml version="1.0" encoding="UTF-8"?>` from inside the DIDL-Lite fragment.
   - Add `xmlns:dlna="urn:schemas-dlna-org:metadata-1-0/"` on `<DIDL-Lite>`, `childCount="<n>"` and `searchable="1"` on every `<container>`, and proper `encodeXmlText()` on `<dc:title>` (instead of stripping `&`/`'`).
   - Emit standards-compliant `protocolInfo` (`http-get:*:<mime>:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000` — omitting bogus `DLNA.ORG_PN` values unless exact profile is known, which is standard for MiniDLNA/Jellyfin/Plex compatibility across Samsung/LG/Sony/VLC).
   - Map `item.uri` to `$mediaBaseUrl/media/${item.id}` in **both** `handleBrowseDirectChildren()` and `handleBrowseMetadata()`.
   - Implement `GetSearchCapabilities` (`dc:title,upnp:class`), `GetSortCapabilities` (`""`), `GetSystemUpdateID` (live monotonic counter from `DlnaMediaIndex`), and `Search` (supporting `upnp:class derivedfrom "..."`, `upnp:class = "..."`, `dc:title contains "..."`, and `*` wildcard within `ContainerID`).
5. **Scan Readiness & Observable Indexing State (`DlnaMediaIndex`):**
   - Add `awaitScanIfRunning(timeoutMs: Long = 5_000L)` using `scanLatch?.await(timeoutMs, TimeUnit.MILLISECONDS)` called at the start of `Browse` and `Search`.
   - Wrap `rescan()` body in `try / finally` so `isScanning` is always cleared and `latch.countDown()` is always called even on cancellation or exception.
   - Increment an `AtomicInteger` `systemUpdateId` whenever a rescan finishes (or when folders are cleared).
   - When `sharedFolders` is empty on `rescan()`, still clear all non-virtual indexed items and update state to 0 items (instead of returning early with stale items).
   - Expose `data class DlnaScanState(val isScanning: Boolean, val indexedCount: Int, val folderCount: Int)` via a thread-safe `MutableLiveData<DlnaScanState>` (or callback into `FileServerService.ServerState`) so `DlnaHostActivity` updates in real time.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaLog.kt` — Unit-test-safe logging wrapper
- **What:** Tiny internal logging facade (`d`, `i`, `w`, `e`) delegating to `android.util.Log` inside `try { ... } catch (_: Throwable) {}`.
- **Key details:** Prevents `RuntimeException: Method ... in android.util.Log not mocked` in plain-JUnit tests across `DlnaContentDirectory`, `DlnaConnectionManager`, `DlnaXmlParser`, `DlnaSecurityFilter`, and `DlnaMediaIndex`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/server/DlnaSecurityFilterTest.kt` — Unit tests for path validation & rate limiter
- **What:** Plain-JUnit tests covering `validatePath` across `file://`, raw paths, `saf://<id>`, `saf:///storage/...`, `smb://`, `webdav://`, path traversal (`..`, `%2e%2e`, prefix-collision `/Movies2` vs `/Movies`), and `TokenBucket` refill + last-token consumption.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/server/DlnaContentDirectoryTest.kt` — Unit tests for ContentDirectory SOAP & DIDL-Lite
- **What:** Plain-JUnit tests covering `Browse` (`BrowseMetadata` + `BrowseDirectChildren` with HTTP `/media/{id}` URLs and `childCount`), `Search` (video/audio/image class filter, title filter, `*`), `GetSearchCapabilities`, `GetSortCapabilities`, `GetSystemUpdateID`, XML-escaped `<Result>` (no CDATA, no inner XML prolog), special characters (`&`, `'`, quotes) in titles, and UPnP SOAP fault formatting.

---

## Files to Modify

### 1. Storage & URI Resolution Layer

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/SafTreeManager.kt`
- **What:** Fix `resolveTreeAndDocId()` (lines 190–196) to handle 3-slash `saf:///storage/...` URIs.
- **Key details:** If `norm.startsWith("saf://")` and `locationId.isEmpty()` (or `getLocationById(context, locationId) == null` when the suffix after `saf://` starts with `/`), strip `saf://` to get the filesystem path (e.g. `/storage/emulated/0/Movies`) and fall through to `findMatchingTreeEntry(context, path)` at line 289. Also mirror the same fallback in `exists()` (lines 609–614) and `hasTreePermissionForPath()` (lines 146–149).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/UfmFileSystemBridge.kt`
- **What:** Complete missing storage schemes (`idrive-e2`, `webdav`) in `listFiles()` and `openInputStream()`, fix `startOffset` skipping on `sftp` and `nfs`, and replace `!!` with safe `?: throw IOException(...)` lookups.
- **Key details:**
  - `listFiles()` (lines 110–193): handle `"s3", "idrive-e2"` together via `S3ShareClient.listFiles`, and add `"webdav"` via `WebDavShareClient.listFiles` (which also handles RClone remotes mapped to `ShareType.WEBDAV`).
  - `openInputStream()` (lines 245–323): handle `"s3", "idrive-e2"` and `"webdav"`; add `if (startOffset > 0) stream.skip(startOffset)` (using a loop helper `skipFully(stream, startOffset)` since `InputStream.skip` can return partial skips) for `sftp`, `nfs`, `saf`, and all cloud/network streams; replace `!!` with `?: throw IOException(...)`.
  - `listFiles()` for `"saf"` (line 168): if `id.isEmpty()` and `path.isNotEmpty()`, pass `"saf://$path"` cleanly to `SafTreeManager.listFiles(context, fullSafPath)` (and same in `openInputStream` line 315).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaServerPrefs.kt`
- **What:** Fix `validateFolderUri()` (lines 124–139) so `"/storage/emulated"` does not reject valid internal storage paths like `/storage/emulated/0/Movies` (reject exact `"/storage/emulated"` only, not its `/0/...` children).

---

### 2. DLNA Security, XML & Protocol Layer

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaSecurityFilter.kt`
- **What:** Fix `TokenBucket` rate-limiter lockout bugs and rewrite `validatePath()` to be URI-scheme-aware.
- **Key details:**
  - `TokenBucket` (lines 49–77): use fractional `Double` token accumulator (synchronized or guarded) so `tryConsume()` checks `tokens >= 1.0`, decrements by `1.0`, and returns `true` (fixing both the off-by-one on the last token and fractional refill loss).
  - `validatePath(requestedPath, allowedRoots)` (lines 91–125):
    - Detect scheme via `"://"`.
    - For `file://` or bare `/...` paths: decode `%`-escapes, resolve `File(localPath).canonicalPath` for both requested and root, and verify `canonicalRequested == canonicalRoot || canonicalRequested.startsWith(rootPrefix)`.
    - For virtual schemes (`saf`, `smb`, `ftp`, `sftp`, `nfs`, `tv`, `gdrive`, `onedrive`, `dropbox`, `s3`, `idrive-e2`, `webdav`): parse `(scheme, authority, path)`, reject raw `..` segments or null bytes after URL-decoding, require matching `scheme` + `authority`, and verify normalized path containment (`reqPath == rootPath || reqPath.startsWith(rootPrefix)`).
  - Switch `android.util.Log` calls to `DlnaLog`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaXmlParser.kt`
- **What:** Produce Smart TV-compatible DIDL-Lite XML with accurate `childCount`, proper XML escaping, and valid DLNA protocolInfo/flags.
- **Key details:**
  - Add `val childCount: Int = 0` to `MediaItem` (default `0` for backwards compatibility).
  - In `buildDidlLite(items)`:
    - Omit `<?xml version="1.0" encoding="UTF-8"?>` prolog.
    - Add `xmlns:dlna="urn:schemas-dlna-org:metadata-1-0/"` to `<DIDL-Lite>`.
    - On `<container>`: include `childCount="${item.childCount}" searchable="1"`.
    - On `<dc:title>`: use `encodeXmlText(stripControlChars(item.title))` instead of `sanitizeXmlText()` so `&`, `'`, `"` are escaped rather than deleted.
    - On `<res protocolInfo="...">`: emit `http-get:*:${encodeXmlAttr(item.mimeType)}:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000` (and omit invalid/tiny `DLNA.ORG_PN` values that cause Samsung/LG TVs to reject streams).
  - Switch `android.util.Log` calls to `DlnaLog`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaMediaIndex.kt`
- **What:** Add bounded scan waiting, live `systemUpdateId`, safe `try/finally` scan completion, empty-folder clearing, accurate `childCount` population, `search()` support, and observable `DlnaScanState`.
- **Key details:**
  - Add `data class ScanState(val isScanning: Boolean = false, val indexedMediaCount: Int = 0, val folderCount: Int = 0)` and `@Volatile var scanState` + optional listener callback (`onScanStateChanged: ((ScanState) -> Unit)?`) so `FileServerService` updates `ServerState` without `DlnaMediaIndex` depending on Android `LiveData` (keeps `DlnaMediaIndex` plain-JUnit testable).
  - Add `val systemUpdateId: Int` backed by `AtomicInteger(1)`, incremented on every completed scan or clear.
  - Add `fun awaitScanIfRunning(timeoutMs: Long = 5_000L)`: awaits `scanLatch` if non-null.
  - Fix `rescan()`: if `folders.isEmpty()`, clear non-virtual items, increment `systemUpdateId`, set `isScanning = false`, notify `ScanState(false, 0, 0)`, and return. Wrap coroutine body in `try { ... } finally { isScanning = false; latch.countDown(); ... }`.
  - Track `indexedMediaCount` (unique non-container media files, excluding virtual-category duplicates so UI shows the real file count).
  - Populate `childCount` dynamically in `getItem(id)` and `getChildren(parentId, ...)` from `items[container.id]?.size ?: 0` so every returned container has an exact `childCount`.
  - Add `fun search(containerId: String, searchCriteria: String, startIndex: Int, count: Int): Pair<List<MediaItem>, Int>` supporting `*`, `upnp:class derivedfrom "..."` / `upnp:class = "..."`, and `dc:title contains "..."` (case-insensitive) over the subtree of `containerId` (or root `"0"`).
  - Fix `buildChildUri(parentUri, childName)`: preserve scheme prefix cleanly (e.g. `file:///` stays `file:///...`) and normalize bare `/...` roots to `file:///...`.
  - Switch `android.util.Log` calls to `DlnaLog`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaContentDirectory.kt`
- **What:** Implement all advertised SCPD actions, fix `BrowseMetadata` URL rewriting, await initial scan (5s), use XML-escaped `<Result>` (no CDATA), and return spec-compliant UPnP SOAP faults.
- **Key details:**
  - Dispatch `"Browse"`, `"Search"`, `"GetSearchCapabilities"`, `"GetSortCapabilities"`, and `"GetSystemUpdateID"` in `handleSoapAction()`.
  - Return a `SoapResult(xml: String, isFault: Boolean)` (or helper) so `UfmDlnaServer` sends HTTP `500` on SOAP faults and `200` on success.
  - Call `DlnaMediaIndex.awaitScanIfRunning(5_000L)` in `handleBrowse()` and `handleSearch()`.
  - Pass `baseUrl` into `handleBrowseMetadata()` so single-item metadata responses rewrite `item.uri` to `$mediaBaseUrl/media/${item.id}`.
  - In `buildBrowseResponse()` and `buildSearchResponse()`: use `DlnaXmlParser.encodeXmlText(didlLite)` inside `<Result>...</Result>` (no `<![CDATA[...]]>`), and use `DlnaMediaIndex.systemUpdateId` for `<UpdateID>`.
  - In `buildSoapFault(errorCode, message)`: include `<detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>$errorCode</errorCode><errorDescription>$safeMessage</errorDescription></UPnPError></detail>`.
  - Switch `android.util.Log` calls to `DlnaLog`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaConnectionManager.kt`
- **What:** Fix UPnP ConnectionManager:1 compliance issues.
- **Key details:**
  - `GetCurrentConnectionInfoResponse` (lines 121–142): add `<PeerConnectionID>-1</PeerConnectionID>` and change `<Direction>Input</Direction>` to `<Direction>Output</Direction>`.
  - Fix `UPnPError` namespace (line 186) to `urn:schemas-upnp-org:control-1-0`.
  - Fix `extractIntParam()` (lines 225–236) to walk `Body` -> action element properly instead of `soapBody.firstChild as? Element`.
  - Switch `android.util.Log` calls to `DlnaLog`.

---

### 3. Embedded HTTP Server, SSDP & Foreground Service Layer

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/UfmDlnaServer.kt`
- **What:** Add missing routes, required DLNA/UPnP HTTP headers, DMS-1.50 device description tag, complete SSDP registration/byebye, and live rescan method.
- **Key details:**
  - Add `get("/icon.png")` returning a valid 48x48 PNG rendered from the app launcher/DLNA drawable (cached `ByteArray`) with `ContentType.Image.PNG`.
  - Add minimal GENA handlers for `/cds/event` and `/cms/event` (`SUBSCRIBE` returning `200 OK` with `SID: uuid:...` & `TIMEOUT: Second-1800`; `UNSUBSCRIBE` returning `200 OK`) so TVs subscribing to events don't hit 404/405.
  - Add `<dlna:X_DLNADOC xmlns:dlna="urn:schemas-dlna-org:device-1-0">DMS-1.50</dlna:X_DLNADOC>` inside `<device>` in `buildDeviceDescription()`.
  - In `handleCdsControl()` and `handleCmsControl()`:
    - Fall back to reading the action element local name from `soapBody` if `SOAPACTION` header is absent/blank.
    - Add required `EXT: ""` header and respond with `ContentType.Text.Xml.withCharset(Charsets.UTF_8)`.
    - Return `HttpStatusCode.InternalServerError` (`500`) for SOAP faults, `HttpStatusCode.OK` (`200`) for success.
  - In `handleMediaHead()` and `streamMedia()`:
    - Include `Accept-Ranges: bytes`, `transferMode.dlna.org: Streaming`, and `contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000`.
    - On `HEAD /media/{id}`, respond cleanly with `ContentType.parse(mediaItem.mimeType)` and `Content-Length`.
  - Register all 5 UPnP NT types in `start()` & `notifyRunnable` (`upnp:rootdevice`, `uuid:$udn`, `MediaServer:1`, `ContentDirectory:1`, `ConnectionManager:1`) and send `byebye` for **all 5** in `stop()` so no stale USNs remain in `DlnaSsdpEngine`.
  - Add `fun reloadFoldersAndRescan()` which reloads `DlnaServerPrefs.getSharedFolders(context)`, re-initializes `DlnaMediaIndex`, and triggers `DlnaMediaIndex.rescan()`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/DlnaSsdpEngine.kt`
- **What:** Fix UPnP 1.0 §1.3.2 M-SEARCH response `ST` header and discovery burst handling.
- **Key details:**
  - At line 469, send `ST: ${service.nt}` instead of echoing `ST: $st` when `st == "ssdp:all"`.
  - Increase `MSEARCH_RESPONSE_BURST` from `5` to `20` (allowing normal multi-target Smart TV discovery bursts while still rate-limiting floods).
  - Use a small `ScheduledExecutorService` (e.g. 2 threads) with `schedule(..., delayMs, TimeUnit.MILLISECONDS)` instead of blocking a single thread with `Thread.sleep(delayMs)` so concurrent M-SEARCH requests don't miss their `MX` window.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/FileServerService.kt`
- **What:** Fix DLNA lifecycle state bugs, add `ACTION_RESCAN_DLNA`, and propagate DLNA scan state to `ServerState`.
- **Key details:**
  - Extend `ServerState` (lines 669–680) with `val dlnaScanning: Boolean = false`, `val dlnaIndexedCount: Int = 0`, `val dlnaFolderCount: Int = 0`.
  - Wire `DlnaMediaIndex.onScanStateChanged` to re-post `ServerState` with current scan progress/count.
  - Check `UfmDlnaServer.start()` return value in `startDlnaServer()` (lines 433–435); if `false`, do not set `dlnaServer` or persist `dlna_server_enabled = true`.
  - Fix `onStartCommand()` (line 211), `startFtpServer()` (lines 350–351), and `startSftpServer()` (lines 401–402) to preserve current `dlnaRunning` and `rendererRunning` flags when updating notification & state.
  - Add `ACTION_RESCAN_DLNA` + companion helper `FileServerService.rescanDlna(context)` which calls `dlnaServer?.reloadFoldersAndRescan()` if running.

---

### 4. UI, Settings & Localization Layer

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaServerSettingsActivity.kt`
- **What:** Prevent duplicate shared folders with a toast, and trigger live rescan on save if the DLNA server is running.
- **Key details:**
  - In `folderPickerLauncher` callback (lines 106–115): normalize/compare `uri` against `sharedFolders`; if already present, show `Toast` with `R.string.dlna_folder_already_added` and return without adding.
  - In `saveSettings()` (lines 233–244): after `DlnaServerPrefs.setSharedFolders(...)`, if `FileServerService.isDlnaServerEnabled(this)` is `true`, call `FileServerService.rescanDlna(this)`.
  - On TV: add `OnFocusChangeListener` to `btnBack` and `btnRemoveFolder` in `FolderAdapter` so icon tints invert to `ColorblindPalette.focusFillText(this)` on yellow focus fill.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaHostActivity.kt`
- **What:** Display indexing status & item count, wire manual **Rescan** button, and apply standard TV D-pad focus highlights across all interactive controls.
- **Key details:**
  - Bind `txtDlnaIndexStatus` and `btnDlnaRescan` (visible only when `state.dlnaRunning` is `true`).
  - Render status text from `ServerState`:
    - `state.dlnaScanning` → `@string/dlna_status_scanning` (disable Rescan button while scanning).
    - `state.dlnaIndexedCount == 0` → `@string/dlna_status_no_media`.
    - `state.dlnaIndexedCount > 0` → pluralized `@plurals/dlna_status_indexed_items` (e.g. `128 media items indexed`).
  - `btnDlnaRescan` click → calls `FileServerService.rescanDlna(this)`.
  - On TV (`isTv == true`):
    - Resolve `val focusColors = TvFocusHelper.colors(this)` once.
    - Apply `TvFocusHelper.applyCardFocus(...)` + child `TextView`/`ImageView` tint inversion to `layoutDlnaCard`, `layoutDlnaRendererCard`, and `layoutDlnaSettingsCard`.
    - Apply focus tint inversion to `btnBack` (`tv_text_primary` ↔ `focusColors.onFill`).
    - Ensure `btnDlnaRescan` uses `selector_tv_button` + `tv_button_text_selector` (and is independently focusable via D-pad).
    - Request initial focus on `layoutDlnaCard`.

#### `app/src/main/res/layout/activity_dlna_host.xml` & `app/src/main/res/layout/activity_dlna_host_tv.xml`
- **What:** Add compact indexing status `TextView` (`txtDlnaIndexStatus`) below `txtDlnaUrl` inside the DLNA Media Server card, plus a compact **Rescan** `MaterialButton` (`btnDlnaRescan`), hidden (`visibility="gone"`) when the server is stopped.
- **Key details:**
  - Mobile (`activity_dlna_host.xml`): compact secondary text line + outlined/tonal compact Rescan button inside the Media Server row/column matching existing `mobile_card_text_secondary` and `?attr/colorPrimary`.
  - TV (`activity_dlna_host_tv.xml`): high-contrast `tv_text_secondary` / `tv_text_primary` status line + `MaterialButton` using `android:background="@drawable/selector_tv_button"` and `android:textColor="@color/tv_button_text_selector"` (unfocused frosted glass with crisp white text, focused yellow fill with dark text, respecting Colorblind Palette).

#### `app/src/main/res/values/strings.xml`
- **What:** Add new translatable English strings (no existing English strings modified, so no non-English deletions needed; run `python -u translate_strings.py verify` after adding):
  - `dlna_status_scanning`: `Indexing shared folders…`
  - `dlna_status_no_media`: `0 playable media items found — check shared folders`
  - `dlna_rescan_button`: `Rescan`
  - `dlna_folder_already_added`: `Folder is already in the shared list`
  - `<plurals name="dlna_status_indexed_items">` (`one`: `%d media item indexed`, `other`: `%d media items indexed`)

---

## Data Model
- **`MediaItem` (`DlnaXmlParser.kt`):** Add `val childCount: Int = 0`.
- **`DlnaMediaIndex.ScanState` (`DlnaMediaIndex.kt`):** New lightweight immutable data class `(isScanning: Boolean, indexedMediaCount: Int, folderCount: Int)`.
- **`ServerState` (`FileServerService.kt`):** Add `dlnaScanning: Boolean = false`, `dlnaIndexedCount: Int = 0`, `dlnaFolderCount: Int = 0`.
- **SharedPreferences:** No new SharedPreferences keys or files; existing `"file_server_prefs"` is already backed up by `SettingsBackupManager.kt`.

---

## Dependencies
- No new third-party dependencies required. Uses existing Ktor Netty, Kotlin Coroutines, AndroidX, and JUnit 4 already configured in `app/build.gradle.kts`.

---

## Test Plan
1. **Plain-JUnit Unit Tests (`./gradlew testFossDebugUnitTest`):**
   - `DlnaSecurityFilterTest`: verify `validatePath` accepts valid `file://`, `saf://<id>`, `saf:///storage/...`, `smb://`, `webdav://` children, blocks `..` / `%2e%2e` / sibling prefix `/Movies2` / symlink escapes, and verify `TokenBucket` allows full burst + steady refill without locking out.
   - `DlnaContentDirectoryTest`: verify `Browse` (`BrowseMetadata` & `BrowseDirectChildren`), `Search` (by `upnp:class` and `dc:title` and `*`), `GetSearchCapabilities`, `GetSortCapabilities`, `GetSystemUpdateID`, escaped `<Result>` (no CDATA, no inner `<?xml`), `childCount` on containers, HTTP `/media/{id}` rewriting in both metadata and children, special XML chars in titles, and UPnP SOAP fault XML.
2. **Build Verification:**
   - Compile both FOSS and Google/Amazon debug builds (`./gradlew assembleFossDebug assembleGoogleDebug`) to confirm zero flavour regressions.
   - Run `python -u translate_strings.py verify` after adding new strings.
3. **Manual Device / TV Verification (during `/test`):**
   - Add a local folder, a SAF folder via Android system file manager, and (if available) an SMB/cloud folder in DLNA Settings; verify duplicate folder addition shows toast.
   - Start DLNA Media Server; verify DLNA Host shows `Indexing shared folders…` then `<N> media items indexed` (or `0 playable media items found` for an empty folder).
   - Browse and play video, audio, and image files from a Smart TV and VLC/Kodi; verify folders show accurate counts and playback + seeking work.
   - Add/remove a folder while server is running; verify live auto-rescan updates the UI count and TV listing without restarting the server.
   - Verify Android TV D-pad navigation & focus highlight (yellow fill + dark text/icons, Colorblind Palette compatibility, crisp white text on unfocused controls) on DLNA Host and DLNA Settings.

---

## Risks & Mitigations
- **Risk:** Large SAF or network folders taking >5 seconds to scan on startup → **Mitigation:** `awaitScanIfRunning(5_000L)` bounds the wait so TVs never time out; once the scan finishes, `systemUpdateId` increments and the DLNA Host UI updates live so a quick refresh shows all items.
- **Risk:** `File.canonicalPath` symlink resolution on `file://` URIs when a user adds `/sdcard/Movies` vs `/storage/emulated/0/Movies` → **Mitigation:** Canonicalizing both `requestedPath` and `allowedRoots` resolves `/sdcard` and `/storage/emulated/0` to the same canonical prefix, eliminating false rejections while blocking real symlink escapes outside the shared folder.
- **Risk:** `MaterialCardView` on TV having `btnDlnaRescan` nested inside a focusable `layoutDlnaCard` could trap or skip D-pad focus → **Mitigation:** Place `btnDlnaRescan` as a sibling row/footer control or configure `android:descendantFocusability="afterDescendants"` + explicit `nextFocusUp`/`nextFocusDown` in `activity_dlna_host_tv.xml` so D-pad navigation smoothly visits both the server toggle card and the Rescan button.
- **Risk:** Changing DIDL-Lite from CDATA to entity-escaped XML breaking existing UFM DLNA client (`DlnaSoapClient.kt`) → **Mitigation:** Standard DOM/SAX XML parsers automatically decode both CDATA and XML entities transparently when reading `<Result>.textContent`; we will verify `DlnaSoapClient.kt` parses entity-escaped `<Result>` cleanly in unit tests.
