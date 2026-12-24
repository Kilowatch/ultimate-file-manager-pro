# Code Review: BitTorrent Engine Degradation & Settings Activity Resolution Safety

## Summary
The core implementation cleanly gates `libtorrent4j` before native `dlopen` on Android 8.0–8.1 (API 26–27), decouples HTTP/Room initialization from `TorrentEngine`, implements `UFMStandard` Mobile & TV unavailable notices, and routes Settings Activity launches through `SafeActivityLauncher`. Three parallel review passes identified **0 Critical**, **10 Major**, **11 Minor**, and **5 Suggestions** (all pre-approved by the user for immediate remediation before `T011`).

## Findings

### 🔴 Critical
- None.

### 🟠 Major
1. **[DownloadTransferManager.kt:839-853]** `startTorrentFileDownload(Uri)` copies the content URI into `cacheDir` before checking `TorrentEngineAvailability.isAvailable()`, leaking orphan `.torrent` cache files when unavailable — *Fix: Guard before writing `tempFile` and delete `tempFile` on failure.*
2. **[DownloadTransferManager.kt:142,191-295]** `torrentEngine` / `httpEngine` / `constraintMonitor` are not `@Volatile` and `initEnginesIfNeeded` is unsynchronized, risking duplicate `TorrentEngine` instances across UI, server, and WorkManager threads — *Fix: Add `@Volatile` and double-checked locking with a dedicated `initLock`.*
3. **[DownloadTransferManager.kt:684,748; PairingServer.kt:1686,1731; FileServer.kt:4718,4756]** `startTorrentDownload` / `startTorrentFileDownload` return `Unit` when `TorrentEngine` fails inside `initEnginesIfNeeded`, causing servers to return false-positive HTTP `200 {"success":true}` and leak `cacheFile` — *Fix: Return `Boolean`, return HTTP `501` when false, and delete `cacheFile` on failure/throw.*
4. **[DownloadTransferManager.kt:691-702,760]** Secondary `LinkageError` is uncaught in `startTorrentDownload` and silently swallowed by `runCatching` in `startTorrentFileDownload` without calling `markUnavailable` — *Fix: Catch `LinkageError` explicitly, call `markUnavailable(NATIVE_LOAD_FAILED, ...)`, and return `false`.*
5. **[PairingServer.kt:1701,1749]** Raw string interpolation `"{\"error\":\"${e.message}\"}"` risks malformed JSON / JSON injection — *Fix: Use `JSONObject().put("error", ...).toString()`.*
6. **[PairingServer.kt:1679,1717; FileServer.kt:4711,4742]** Client-supplied `saveDir` bypasses `isPathAllowed(...)`, allowing arbitrary directory writes (including app-private storage) — *Fix: Validate `saveDir` via `isPathAllowed(...)` and reject with HTTP `403`.*
7. **[DownloadManagerActivity.kt:949-980,358-367]** `showTorrentUnavailableDialog()` is not tracked or dismissed in `onDestroy()`, risking `WindowLeaked` and stacked duplicate dialogs — *Fix: Track `activeTorrentUnavailableDialog`, dismiss before re-showing, clear on dismiss, and dismiss in `onDestroy()`.*
8. **[DownloadManagerActivity.kt:1526-1535]** `showTransferActionDialog()`'s Resume action does not show `showTorrentUnavailableDialog()` when resuming a torrent/magnet on an unsupported device — *Fix: Show `showTorrentUnavailableDialog()` after `resumeTransfer(...)` when non-HTTP and unavailable.*
9. **[SafeActivityLauncher.kt:42-61]** Calling `startActivitySafely` from a non-`Activity` `Context` without `FLAG_ACTIVITY_NEW_TASK` throws uncaught `AndroidRuntimeException` — *Fix: Unwrap `ContextWrapper` and add `FLAG_ACTIVITY_NEW_TASK` on an intent copy for non-Activity contexts.*
10. **[SafeActivityLauncher.kt:48]** Unconditional `intent.resolveActivity(packageManager)` causes false negatives for implicit/cross-app intents on Android 11+ (`targetSdk = 37`) — *Fix: Restrict `resolveActivity` pre-check to same-package explicit intents.*

### 🟡 Minor
1. **[DownloadTransferManager.kt:900-919]** Constraint check precedes availability check in `resumeTransfer`, leaving torrents stuck in `QUEUED_WIFI` on unsupported devices — *Fix: Check `!isTorrentEngineReady()` before constraint evaluation.*
2. **[PairingServer.kt:1674,1711; FileServer.kt:4705,4736]** Hardcoded `"Android 9 or higher"` error string even on `NATIVE_LOAD_FAILED` — *Fix: Branch on `TorrentEngineAvailability.unavailableReason()`.*
3. **[FileServer.kt:4739]** Unbounded body read in `handleDownloadManagerAddTorrent` / `AddMagnet` — *Fix: Enforce 64 KB / 10 MB body size caps.*
4. **[TorrentEngineAvailability.kt:90-94]** `markUnavailable(NATIVE_LOAD_FAILED)` can overwrite `ANDROID_VERSION_TOO_OLD` — *Fix: Preserve `ANDROID_VERSION_TOO_OLD` if already latched.*
5. **[PairingServer.kt; FileServer.kt]** Verbose FQCN references to `TorrentEngineAvailability` — *Fix: Import `TorrentEngineAvailability`.*
6. **[activity_download_manager.xml:174]** Fixed `64dp` height on top cards risks vertical clipping at larger font scales when `txtTorrentUnavailableBadge` is visible — *Fix: Use `layout_height="wrap_content"` + `minHeight="64dp"` on the three top cards.*
7. **[dialog_torrent_unavailable_tv.xml:57-67]** TV `btnDismiss` omits `android:insetTop="0dp"`, `android:insetBottom="0dp"`, and `android:textAllCaps="false"` — *Fix: Add them for `UFMStandard` parity.*
8. **[RemoteDownloadManagerActivity.kt:461,595-599]** Remote preview-skipped toast always says `"requires Android 9+"` even on `NATIVE_LOAD_FAILED` — *Fix: Branch on `unavailableReason()`.*
9. **[DownloadManagerActivity.kt:231,342-350]** `applyTorrentAvailabilityUi()` is only called in `onCreate()`, not `onResume()` — *Fix: Also call in `onResume()`.*
10. **[SettingsActivity.kt:1851-1854]** `safCopyDestPickerLauncher.launch(intent)` is unguarded — *Fix: Guard via `SafeActivityLauncher.launchSafely(...)`.*
11. **[SafeActivityLauncher.kt:14-15,45,50,59]** Logs full `intent.toString()` (may contain `dat=` URIs), misses `@StringRes` on `fallbackMessageResId`, and KDoc over-promises plain-JVM `ActivityNotFoundException` construction — *Fix: Log only `component`/`action`, add `@StringRes`, and clarify KDoc.*

### 🔵 Suggestions
1. **[PairingServer.kt; FileServer.kt]** Extract a shared helper for `501 Not Implemented` torrent-unavailable responses.
2. **[activity_download_manager_tv.xml:274]** Localize pre-existing hardcoded `"Magnet URI or .torrent file"` subtitle on TV torrent card.
3. **[RemoteDownloadManagerActivity.kt:607-626]** Pass already-read bytes / clean up temporary `.torrent` cache file in `handlePickedTorrentUri()` when local preview is skipped.
4. **[SafeActivityLauncher.kt:51]** Guard `Toast.makeText` with a main-looper check / `Handler(Looper.getMainLooper()).post` so off-main-thread callers never crash.
5. **[SettingsActivity.kt:200]** Shorten redundant `android.content.Context` to `Context` in `SettingsActivity.start`.

## Checklist Coverage
- **Clean:** UFMStandard TV focus & Colorblind Palette selectors, R8/ProGuard hygiene (zero new keep rules), `android.util.Log` hygiene in `TorrentEngineAvailability`, string addition cleanliness (zero modified existing keys).
- **Findings addressed:** Concurrency/locking, server path validation & JSON escaping, dialog lifecycle, Android 11+ `resolveActivity`, layout font-scale resilience.

## Verdict
**Approved — All 10 Major, 11 Minor, and 5 Suggestion findings fixed** prior to `T011`. Proceeding to unit tests, build verification, `CHANGELOG.md`, and translation sync.
