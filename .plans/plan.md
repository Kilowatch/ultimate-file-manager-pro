# Implementation Plan: IDM-Level Download Manager

## Goals
Upgrade Ultimate File Manager Pro's built-in HTTP/HTTPS Download Manager to desktop-class (IDM-level) capabilities across Mobile and Android TV (Google Play, Amazon, FOSS/F-Droid) with **zero new third-party dependencies** and **100% store-policy compliance**, satisfying every requirement in `.plans/spec.md` and `.plans/clarifications.md`:
1. **Multi-segment parallel HTTP/HTTPS engine** (default 8 connections, configurable 1–16, 2 MB min split, dynamic work-stealing, `Content-Disposition` filename detection, `ETag`/`Last-Modified` resume validation, transparent single-stream fallback, `.ufmpart` partial isolation + atomic rename).
2. **Queue, concurrency & scheduling** (default 3 max concurrent downloads, priority levels High/Normal/Low + manual reorder, Pause/Resume/Retry All, 3 auto-retries with 5s/15s/45s backoff, WorkManager recurring time-window scheduler, Wi-Fi / charging / low-battery / roaming constraints, unified UI coordination with `TorrentEngine`).
3. **Global & per-download speed limiter** (shared token-bucket rate limiter taking effect immediately without restarting transfers, plus Download Details telemetry & per-segment progress visualization).
4. **Link, auth & batch power tools** (Refresh expired URL without losing progress, Advanced Options with custom headers/Cookie/Referer/User-Agent/Basic Auth encrypted via `VaultCrypto`, Batch URL import via paste / `.txt` / `[01-10]` wildcard sequences, opt-in Clipboard URL capture).
5. **Auto-categorization, duplicate handling, checksum verification & Room persistence** (opt-in customizable extension-to-folder rules, auto-rename / overwrite / ask duplicate handling, MD5 & SHA-256 verification, crash/reboot-resilient Room persistence with exact per-segment offsets, Settings Backup & Restore compatibility).
6. **Full Mobile + Android TV parity** (one Activity / two layouts for new `DownloadSettingsActivity`, `UFMStandard` glass dialogs/spinners/scrollbars, and strict TV 3-state Focused / Selected-Checked / Unfocused readability with Colorblind Palette support).

---

## Architecture Overview

```mermaid
flowchart TD
    UI["DownloadManagerActivity & DownloadSettingsActivity<br/>(Mobile + TV layouts)"]
    Router["HttpLinkRouterActivity / Share Intent / Clipboard"]
    DTM["DownloadTransferManager (Singleton Orchestrator)<br/>Queue, Concurrency Cap, Priority, Constraints, Auto-Retry"]
    DB[("DownloadDatabase (Room: ufm_downloads.db)<br/>DownloadEntity, DownloadSegmentEntity, DownloadScheduleEntity")]
    Prefs["DownloadPreferencesManager (ufm_download_prefs)<br/>Auto-synced with SettingsBackupManager"]
    Crypto["VaultCrypto (AndroidKeyStore AES-256-GCM)<br/>Encrypts per-download Auth/Cookie headers"]
    Engine["HttpDownloadEngine (Multi-Segment Engine)<br/>Probe + N Worker Threads + Work-Stealing + TokenBucketLimiter"]
    Torrent["TorrentEngine (Existing libtorrent4j)<br/>Unified pause/resume/speed-cap hooks"]
    Service["DownloadService (Foreground Service: dataSync)<br/>WakeLock, WifiLock, Pause/Cancel Notif Actions"]
    WM["DownloadScheduleWorker (WorkManager)<br/>Android-15-safe Start/Stop Time-Window Triggers"]

    Router --> UI
    UI <--> DTM
    UI <--> Prefs
    DTM <--> DB
    DTM <--> Prefs
    DTM --> Crypto
    DTM <--> Engine
    DTM <--> Torrent
    DTM <--> Service
    WM --> DTM
```

### Key Architectural Decisions
- **Zero New Dependencies:** Uses existing `Room 2.6.1` (KSP), `WorkManager 2.10.1`, `VaultCrypto` (AndroidKeyStore AES-256-GCM), `Gson 2.11.0`, `Coroutines 1.7.3`, and `java.net.HttpURLConnection` + `java.io.RandomAccessFile`. Avoids DEX bloat, preserves R8 >80% scores, and requires no new privacy-policy/license entries.
- **Partial File Safety:** HTTP downloads write to `<targetFile>.ufmpart` during transfer and atomically `renameTo(<targetFile>)` upon 100% completion (followed by `MediaScannerConnection.scanFile`). Incomplete files are never exposed to media scanners or external apps.
- **Shared Token-Bucket Rate Limiter (`DownloadSpeedLimiter`):** Thread-safe, lock-free/synchronized token bucket supporting both a global bucket (shared across all active HTTP segments) and an optional per-download bucket. Calling `setLimitBytesPerSec()` takes effect on the very next 16–64 KB read chunk with zero restart. For Torrents, `DownloadTransferManager` propagates the global speed cap to `TorrentEngine.setDownloadSpeedLimit(bytesPerSec)`.
- **Dynamic Work-Stealing (`HttpDownloadEngine`):** Each active download maintains a synchronized `SegmentCoordinator` holding the mutable list of `SegmentState` objects (`index`, `startByte`, `endByte`, `downloadedBytes`, `status`). When a worker finishes its assigned segment, it queries the coordinator for the active segment with the largest remaining bytes (`>= minSplitSize`, default 2 MB). If found, the coordinator atomically bisects that segment's `endByte`, inserts a new segment for the upper half, persists the split to Room, and immediately assigns the new segment to the idle worker.
- **Credential Protection (`VaultCrypto`):** Per-download custom headers (`Authorization`, `Cookie`, and any user-defined headers) and Basic Auth credentials are serialized to JSON and encrypted with `VaultCrypto.encryptString(...)` before being saved in `DownloadEntity.encryptedHeadersJson`. They are never written to `ufm_download_prefs`, never logged, and stripped automatically on cross-origin HTTP redirects (scheme/host/port mismatch).
- **Android 15+ Safe Scheduling:** `DownloadScheduleWorker` (`CoroutineWorker`) schedules one-time/recurring alarms via `WorkManager` `enqueueUniqueWork` calculated to the next start/stop window boundary. On trigger, it checks active constraints (Wi-Fi, charging, battery, roaming) and asks `DownloadTransferManager` to start/stop scheduled items. On app/device restart, interrupted `DOWNLOADING` items are loaded from Room as `PAUSED` (or auto-resumed on app open if the user enabled "Auto-resume on app open").
- **Pure-Kotlin Unit-Testable Core:** `DownloadSpeedLimiter`, `SegmentSplitter`, `BatchUrlExpander`, `DownloadCategoryMatcher`, `DownloadChecksumVerifier`, `ContentDispositionParser`, and `HttpDownloadUrlExtractor` contain zero `android.util.Log` calls so they run directly in plain JUnit 4 tests (per `android_util_log_breaks_plain_junit.md`).

---

## Data Model

### 1. Room Database: `DownloadDatabase` (`ufm_downloads.db`, version 1)
Follows UFM's standard singleton Room pattern (`exportSchema = false`, `@Volatile INSTANCE`, `synchronized(this)`).

#### `DownloadEntity` (table: `downloads`)
| Column | Type | Notes |
|---|---|---|
| `id` | `String` (`@PrimaryKey`) | UUID for HTTP; info-hash hex for Torrent/Magnet |
| `title` | `String` | Sanitized display/file name |
| `type` | `String` | `DIRECT_HTTP`, `TORRENT`, `MAGNET` |
| `url` | `String` | Active download URL or magnet URI |
| `targetFolderPath` | `String` | Canonical writable directory path |
| `fileName` | `String` | Final sanitized target filename |
| `category` | `String` | `COMPRESSED`, `DOCUMENTS`, `MUSIC`, `PROGRAMS`, `VIDEOS`, `IMAGES`, `OTHER` |
| `state` | `String` | `QUEUED`, `SCHEDULED`, `DOWNLOADING`, `PAUSED`, `QUEUED_WIFI`, `QUEUED_CHARGING`, `QUEUED_BATTERY`, `QUEUED_ROAMING`, `COMPLETED`, `ERROR` |
| `priority` | `Int` | `0 = LOW`, `1 = NORMAL`, `2 = HIGH` |
| `queueOrder` | `Long` | Monotonic order index for user reordering |
| `totalBytes` | `Long` | `-1L` if unknown |
| `downloadedBytes` | `Long` | Sum of segments (or single stream) |
| `supportsRange` | `Boolean` | Server `Accept-Ranges: bytes` / 206 capability |
| `etag` | `String?` | Server `ETag` for resume safety |
| `lastModified` | `String?` | Server `Last-Modified` for resume safety |
| `segmentCount` | `Int` | Configured segments for this download (1–16) |
| `speedLimitBytesPerSec` | `Long` | `0L` = unlimited (uses global limit only) |
| `encryptedHeadersJson` | `String?` | `VaultCrypto`-encrypted JSON of custom headers, `User-Agent`, `Referer`, `Cookie`, Basic Auth |
| `expectedChecksum` | `String?` | Optional user-supplied MD5 or SHA-256 hex |
| `expectedChecksumAlgo` | `String?` | `"MD5"` or `"SHA-256"` |
| `computedChecksum` | `String?` | Last verified hash |
| `retryCount` | `Int` | Current retry attempts used |
| `errorMessage` | `String?` | Latest error message |
| `errorHistoryJson` | `String?` | JSON array of timestamped error strings (capped at 10) |
| `createdAt` | `Long` | Epoch millis |
| `updatedAt` | `Long` | Epoch millis |
| `completedAt` | `Long?` | Epoch millis when finished |

#### `DownloadSegmentEntity` (table: `download_segments`)
| Column | Type | Notes |
|---|---|---|
| `id` | `Long` (`@PrimaryKey(autoGenerate = true)`) | Row ID |
| `downloadId` | `String` (indexed FK → `downloads.id` ON DELETE CASCADE) | Parent download |
| `segmentIndex` | `Int` | Visual ordering index |
| `startByte` | `Long` | Inclusive start offset |
| `endByte` | `Long` | Inclusive end offset (`-1L` for unknown-length single stream) |
| `downloadedBytes` | `Long` | Bytes written in this segment |
| `status` | `String` | `PENDING`, `ACTIVE`, `PAUSED`, `COMPLETED`, `ERROR` |

#### `DownloadScheduleEntity` (table: `download_schedules`)
| Column | Type | Notes |
|---|---|---|
| `id` | `Int` (`@PrimaryKey`, fixed `1`) | Primary schedule config |
| `enabled` | `Boolean` | Schedule active flag |
| `startHour` | `Int` | 0–23 |
| `startMinute` | `Int` | 0–59 |
| `stopEnabled` | `Boolean` | Whether to auto-pause at stop time |
| `stopHour` | `Int` | 0–23 |
| `stopMinute` | `Int` | 0–59 |
| `recurrence` | `String` | `ONCE`, `DAILY`, `WEEKLY` |
| `daysMask` | `Int` | Bitmask Mon(1)..Sun(64) for `WEEKLY` |

### 2. SharedPreferences (`ufm_download_prefs` — already in `SettingsBackupManager.kt`)
All new keys stored strictly as primitives (`Int`, `Long`, `Boolean`, `String`) so `SettingsBackupManager` backs up and restores them automatically (no `Set<String>`, no sensitive credentials):
- `key_default_segments` (`Int`, default `8`, range `1..16`)
- `key_min_split_size_bytes` (`Long`, default `2L * 1024 * 1024`)
- `key_max_concurrent_downloads` (`Int`, default `3`, range `1..5`)
- `key_global_speed_limit_bps` (`Long`, default `0L` = unlimited)
- `key_speed_limit_enabled` (`Boolean`, default `false`)
- `key_auto_retry_count` (`Int`, default `3`, range `0..10`)
- `key_auto_categorize_enabled` (`Boolean`, default `false`)
- `key_category_rules_json` (`String`, default built-in JSON mapping extensions → subfolder names)
- `key_duplicate_policy` (`String`, default `"AUTO_RENAME"` — `AUTO_RENAME`, `OVERWRITE`, `ASK`)
- `key_clipboard_capture_enabled` (`Boolean`, default `false`)
- `key_auto_resume_on_open` (`Boolean`, default `false`)
- `key_require_charging` (`Boolean`, default `false`)
- `key_low_battery_threshold` (`Int`, default `0` = disabled; e.g., `15`, `20`, `30`)
- `key_pause_on_roaming` (`Boolean`, default `false`)
- `key_default_user_agent_preset` (`String`, default `"DEFAULT"` — `DEFAULT`, `MOBILE`, `DESKTOP`, `CUSTOM`)
- `key_custom_user_agent` (`String`, default `""`)

---

## Files to Create

### Core Engine, Persistence & Utilities (`app/src/main/java/za/kilowatch/ultimatefilemanager/download/`)
1. **`db/DownloadEntity.kt`** — Room `@Entity` definitions for `DownloadEntity`, `DownloadSegmentEntity`, and `DownloadScheduleEntity`.
2. **`db/DownloadDao.kt`** — Room `@Dao` with CRUD, atomic segment updates, queue ordering queries, schedule get/upsert, and `DELETE` cascade.
3. **`db/DownloadDatabase.kt`** — Room `@Database` (`ufm_downloads.db`, version 1) following UFM's singleton `getInstance(context)` pattern.
4. **`DownloadSpeedLimiter.kt`** — Thread-safe token-bucket bandwidth throttler supporting live updates to global and per-download caps (`acquire(bytes)`). Pure Kotlin, zero Android imports.
5. **`SegmentSplitter.kt`** — Pure-Kotlin segment math: initial range partitioning (`computeInitialSegments`), dynamic work-stealing (`stealLargestSegment`), `ETag`/`Last-Modified` mismatch detection, and `Content-Disposition` filename parsing (`RFC 5987` `filename*=` and `filename=`).
6. **`BatchUrlExpander.kt`** — Pure-Kotlin batch URL parser supporting multi-line paste, `.txt` input, and wildcard sequence expansion (e.g., `[01-10]`, `[1-100:2]`) with per-line validation summary (valid vs. skipped) and max-expansion safety cap (e.g., 500 URLs).
7. **`DownloadCategoryMatcher.kt`** — Pure-Kotlin extension-to-category resolver and customizable rule parser/serializer (`Compressed`, `Documents`, `Music`, `Programs`, `Videos`, `Images`, `Other`).
8. **`DownloadChecksumVerifier.kt`** — Streaming MD5 & SHA-256 calculator (64 KB chunks, cancellable) returning lowercase hex and constant-time-safe comparison against expected hash.
9. **`DownloadCredentialStore.kt`** — Helper wrapping `VaultCrypto.encryptString` / `decryptString` for per-download headers (`User-Agent`, `Referer`, `Cookie`, custom `Map<String, String>`, Basic Auth) with safe redaction for UI/logs and cross-origin redirect stripping.
10. **`DownloadConstraintMonitor.kt`** — Monitors Wi-Fi, roaming/metered state (`ConnectivityManager`), charging state, and battery percentage (`BatteryManager` / `ACTION_BATTERY_CHANGED` + `ACTION_POWER_CONNECTED`/`DISCONNECTED`), notifying `DownloadTransferManager` when constraints change.
11. **`DownloadScheduleWorker.kt`** — `CoroutineWorker` scheduling and executing start/stop time-window triggers via `WorkManager` (`enqueueUniqueWork`), computing next valid window for `ONCE`, `DAILY`, and `WEEKLY` schedules.

### UI & Custom Views (`app/src/main/java/za/kilowatch/ultimatefilemanager/download/`)
12. **`SegmentedProgressView.kt`** — Lightweight custom `View` rendering N parallel segment bars (completed/active/paused/error segments in crisp high-contrast colors respecting theme/colorblind palette) for both the download list card and the Download Details dialog.
13. **`DownloadSettingsActivity.kt`** — Single Activity class (mobile + TV layouts) with `attachBaseContext(LocaleHelper.wrap(newBase))` and `EdgeToEdge.enable(this)` on mobile. Manages engine settings (default segments 1–16, max concurrent 1–5, global speed limit, auto-retry, User-Agent preset), organization (auto-categorization toggle + editable category rules, duplicate policy), automation & constraints (clipboard capture, auto-resume on app open, Wi-Fi/charging/low-battery/roaming), and links to Scheduler.

### Layouts (`app/src/main/res/layout/`)
14. **`activity_download_settings.xml`** & **`activity_download_settings_tv.xml`** — UFMStandard toolbar (56dp mobile / 72dp TV), scrollable settings sections (`scrollbars="vertical"`, `fadeScrollbars="true"`), custom UFMStandard spinners, TV 3-state focus/checked/unfocused controls.
15. **`dialog_download_details.xml`** & **`dialog_download_details_tv.xml`** — Glass dialog (`bg_dialog_glass`, `R.style.UFM_Dialog`, `fillViewport="true"`) showing live/average speed, elapsed/ETA, server range status, `SegmentedProgressView` + per-segment list, destination path, priority selector, per-download speed cap, Refresh URL button, Verify Checksum button, Open / Reveal in Folder, and error history.
16. **`dialog_batch_download.xml`** & **`dialog_batch_download_tv.xml`** — Glass dialog for multi-line URL paste, `.txt` file import button, wildcard `[01-10]` sequence generator with live preview count & validation summary, destination folder, and category/schedule toggles.
17. **`dialog_download_scheduler.xml`** & **`dialog_download_scheduler_tv.xml`** — Glass dialog for enabling/disabling schedule, start time & optional stop time pickers, recurrence (`Once` / `Daily` / `Weekly`), and TV-focusable / checked day-of-week pills (`selector_tv_button` with `state_checked`).
18. **`dialog_download_refresh_url.xml`** & **`dialog_download_refresh_url_tv.xml`** — Glass dialog for updating an expired download URL (with Paste button + optional updated Cookie/Referer) and resuming from existing byte offset.
19. **`dialog_download_checksum.xml`** & **`dialog_download_checksum_tv.xml`** — Glass dialog for selecting MD5 / SHA-256, entering/pasting expected hash, showing live progress, Match / Mismatch badge, and Copy Hash button.
20. **`dialog_download_speed_limit.xml`** & **`dialog_download_speed_limit_tv.xml`** — Quick glass dialog triggered by the toolbar Speed Limit pill (toggle + KB/s or MB/s input + quick presets: Unlimited, 500 KB/s, 1 MB/s, 5 MB/s, 10 MB/s).
21. **`dialog_download_category_rules.xml`** & **`dialog_download_category_rules_tv.xml`** — Glass dialog for viewing/editing extension lists and subfolder names per category (with Reset to Defaults).

### Unit Tests (`app/src/test/java/za/kilowatch/ultimatefilemanager/download/`)
22. **`SegmentSplitterTest.kt`** — Tests initial splitting, min-split threshold, dynamic work-stealing, `Content-Disposition` RFC 5987 & quoted parsing, and `ETag`/`Last-Modified` validation.
23. **`DownloadSpeedLimiterTest.kt`** — Tests global + per-download throttling accuracy and live cap changes.
24. **`BatchUrlExpanderTest.kt`** — Tests multi-line paste, invalid line filtering, zero-padded `[01-10]` & stepped sequences, and max-cap protection.
25. **`DownloadCategoryMatcherTest.kt`** — Tests default rules, custom extension overrides, and fallback to `Other`.
26. **`DownloadChecksumVerifierTest.kt`** — Tests MD5 & SHA-256 calculation, match/mismatch, and cancellation.
27. **`HttpDownloadEngineMultiSegmentTest.kt`** — Local loopback `ServerSocket` HTTP test server verifying real 8-segment parallel download + work-stealing (SHA-256 byte-identical), 200 OK non-range fallback, 416 / ETag mismatch handling, 401/403 expired URL + Refresh URL resume, pause/resume from persisted segment state, and cross-origin redirect header stripping.

---

## Files to Modify

### 1. `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadPreferencesManager.kt`
- **What:** Add all new primitive preference getters/setters (`defaultSegments`, `minSplitSizeBytes`, `maxConcurrentDownloads`, `globalSpeedLimitBps`, `isSpeedLimitEnabled`, `autoRetryCount`, `isAutoCategorizeEnabled`, `categoryRulesJson`, `duplicatePolicy`, `isClipboardCaptureEnabled`, `isAutoResumeOnOpen`, `requireCharging`, `lowBatteryThreshold`, `pauseOnRoaming`, `userAgentPreset`, `customUserAgent`).
- **Key details:** Keep all keys inside `PREFS_NAME = "ufm_download_prefs"` using primitives only so `SettingsBackupManager` automatically exports/imports them without schema bumps.

### 2. `app/src/main/java/za/kilowatch/ultimatefilemanager/download/HttpDownloadEngine.kt`
- **What:** Upgrade from single-stream `HttpURLConnection` to a full multi-segment parallel download engine with pre-download server probing, dynamic work-stealing, `.ufmpart` isolation + atomic rename, custom headers/Basic Auth (via `DownloadCredentialStore`), cross-origin redirect header stripping, `ETag`/`Last-Modified` validation, and `DownloadSpeedLimiter` integration.
- **Key details:**
  - Fix existing `pause()` socket-disconnect cleanup bug (never drop persisted/paused task state on pause-induced `IOException`).
  - Expose `probeUrl(url, headers)` returning `ProbeResult(fileName, totalBytes, supportsRange, etag, lastModified, finalUrl)`.
  - Expose `startOrResumeDownload(request: HttpDownloadRequest, existingSegments: List<SegmentState>, globalLimiter: DownloadSpeedLimiter)` and `updatePerDownloadSpeedLimit(id, bps)`.
  - Report per-segment progress snapshots (`List<SegmentProgress>`) + active connection count + aggregate speed/ETA to `HttpListener` (throttled to `>= 400ms`).
  - Persist segment byte offsets periodically (e.g., every 1–2s and on pause/error/completion) via callback to `DownloadTransferManager` → Room.

### 3. `app/src/main/java/za/kilowatch/ultimatefilemanager/download/TorrentEngine.kt`
- **What:** Add a minimal `setDownloadSpeedLimit(bytesPerSec: Long)` method applying `SettingsPack().downloadRateLimit(bytesPerSec.toInt())` via `sessionManager.applySettings(sp)` (0 = unlimited).
- **Key details:** Leaves all zero-seeding, tracker, JNI safety, and alert-mask logic untouched.

### 4. `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadTransferManager.kt`
- **What:** Upgrade from in-memory list to Room-backed queue & lifecycle orchestrator.
- **Key details:**
  - Hydrate persisted `DownloadEntity` + `DownloadSegmentEntity` from `DownloadDatabase` on init (transitioning any stale `DOWNLOADING` rows to `PAUSED`, or queueing them for resume if `isAutoResumeOnOpen` is enabled).
  - Enforce `maxConcurrentDownloads` queue scheduling sorted by `(priority DESC, queueOrder ASC)`.
  - Implement `pauseAll()`, `resumeAll()`, `retryAllFailed()`, `setPriority(id, priority)`, `reorderQueue(id, moveUpOrTop)`, `refreshDownloadUrl(context, id, newUrl, updatedHeaders?)`, `setGlobalSpeedLimit(bps)`, `setItemSpeedLimit(id, bps)`, `enqueueBatchDownloads(...)`, `applyScheduleWindowStart(context)`, `applyScheduleWindowStop()`.
  - Implement automatic retry with exponential backoff (5s / 15s / 45s) on transient `IOException` / 5xx errors (skipping retry on 401/403/404/410 so user gets immediate Refresh URL prompt).
  - Integrate `DownloadConstraintMonitor` for Wi-Fi, charging, low-battery, and roaming pause/auto-resume.
  - Apply `DownloadCategoryMatcher` (when auto-categorization is enabled and no manual per-download folder override was set) and `DuplicatePolicy` (`AUTO_RENAME`, `OVERWRITE`, `ASK`).

### 5. `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadService.kt`
- **What:** Add notification action buttons (**Pause All** and **Cancel All**) via `PendingIntent`s handled in `onStartCommand(intent, ...)`, and display aggregate speed + active/queued counts cleanly.
- **Key details:** Preserve `FOREGROUND_SERVICE_TYPE_DATA_SYNC`, 500ms coalesced notification updates on `ufm-download-notif`, WakeLock/WifiLock, and Android 15 `onTimeout()` handling.

### 6. `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadTransferAdapter.kt`
- **What:** Bind `SegmentedProgressView` for HTTP downloads, display priority badge, connection count (e.g., `8 conn`), category chip, state-specific subtitles (`Queued`, `Scheduled`, `Waiting for Charger`, `Retrying (1/3)...`), and support click (Completed → open file; Active/Paused/Queued/Failed → Download Details) + long-press/overflow menu.
- **Key details:** Preserve `setHasStableIds(true)` (FNV-1a 64-bit) and `PAYLOAD_PROGRESS` partial binding so Android TV D-pad focus never jumps during live progress updates.

### 7. `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadManagerActivity.kt`
- **What:** Wire new toolbar controls (Speed Limit pill, Scheduler button, Download Settings button, Batch Add button, Global Pause/Resume/Retry All), Status & Category filter chips + search bar, opt-in Clipboard URL banner/auto-fill on `onResume` / Add Download, upgraded `dialog_direct_download` (collapsible Advanced Options: custom filename, headers, Cookie, Referer, User-Agent, Basic Auth, segments, speed limit, checksum, schedule toggle), Download Details dialog, Refresh URL dialog, Checksum dialog, and completed-file Open (`ProtectedFileOpener.openFile`) + Reveal in Folder (`FileBrowserActivity` with `EXTRA_FOCUS_PATH`).
- **Key details:** Preserve existing Smart Link Router, Share intent, Torrent/Magnet flows, and `DownloadLegalGateHelper`.

### 8. Existing Layouts to Update (`app/src/main/res/layout/`)
- **`activity_download_manager.xml`** & **`activity_download_manager_tv.xml`**: Add toolbar quick actions (Speed Limit pill, Scheduler icon, Settings icon), Batch URLs card/button, Pause All / Resume All bar, Search + Status/Category filter chips (TV uses `selector_tv_button` with `state_checked` for 3-state focus/selected/unfocused clarity).
- **`item_download_transfer.xml`** & **`item_download_transfer_tv.xml`**: Add `SegmentedProgressView` (shown for HTTP multi-segment; standard `ProgressBar` for Torrents/indeterminate), connection count / priority indicator, and overflow button.
- **`dialog_direct_download.xml`** & **`dialog_direct_download_tv.xml`**: Add collapsible **Advanced Options** section inside a `NestedScrollView` (`scrollbars="vertical"`, `fadeScrollbars="true"`, `fillViewport="true"`) with custom filename, segment count selector, speed limit, User-Agent spinner (UFMStandard), Referer, Cookie, custom headers, Basic Auth, expected checksum, and "Add to Schedule" toggle. Also fix existing mobile `btnPasteClipboard` label (`@string/download_paste_url` instead of `@string/download_action_start`).

### 9. `app/src/main/AndroidManifest.xml`
- **What:** Register `.download.DownloadSettingsActivity` (`android:exported="false"`).

### 10. `app/src/main/res/values/strings.xml` (+ translation sync)
- **What:** Add all new translatable strings for IDM Download Manager, Download Settings, Scheduler, Batch Import, Details, Refresh URL, Checksum, Categories, and Constraints.
- **Key details:** If any existing English string is modified, delete that key from all `values-*/strings.xml` (per String Updates rule), and run `python -u translate_strings.py verify` as the final implementation task.

### 11. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`
- **What:** Verify `ufm_download_prefs` restore hook (around line 801) also refreshes `DownloadTransferManager.reloadPreferences(context)` and reschedules `DownloadScheduleWorker` if needed. No new `prefsMapping` entry required since `ufm_download_prefs` is already registered!

### 12. Icon Registration (only if any new `ic_*.xml` drawable is created)
- Prefer reusing existing project drawables (`ic_link`, `ic_settings`, `ic_speed` / `ic_timer` / `ic_schedule`, `ic_pause`, `ic_play`, `ic_refresh`, `ic_check`, `ic_folder`, `ic_copy`, `ic_filter`, `ic_search`) first. Any newly created `ic_*.xml` drawable MUST be registered across all required files in `CLAUDE.md`'s Icon Registration Checklist (`IconCustomizationManager`, `IconCustomizationActivity`, `IconPackExportActivity`, `strings.xml`).

---

## Dependencies
- **None added.** Reuses existing project dependencies:
  - `androidx.room:room-runtime/ktx/compiler:2.6.1` (KSP)
  - `androidx.work:work-runtime-ktx:2.10.1`
  - `com.google.code.gson:gson:2.11.0`
  - `kotlinx-coroutines-core/android:1.7.3`
  - `VaultCrypto` (AndroidKeyStore AES-256-GCM)
  - `junit:4.13.2` + `org.robolectric:4.12.1` for tests

---

## Test Plan
- **Automated Unit Tests (`./gradlew :app:testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.download.*"`):**
  - `SegmentSplitterTest`: range partitioning, min-split guard, dynamic work-stealing, `Content-Disposition` parsing, ETag/Last-Modified validation.
  - `DownloadSpeedLimiterTest`: global & per-item throttling rates, live cap updates.
  - `BatchUrlExpanderTest`: multi-line paste, wildcard `[01-10]` & stepped expansion, invalid-line filtering, cap guard.
  - `DownloadCategoryMatcherTest`: extension matching, custom rules JSON round-trip, fallback.
  - `DownloadChecksumVerifierTest`: MD5 & SHA-256 verification and mismatch detection.
  - `HttpDownloadEngineMultiSegmentTest`: real loopback HTTP server testing 8-segment parallel download + work-stealing + SHA-256 integrity, 200 OK fallback, 416/ETag mismatch, 401/403 Refresh URL resume, pause/kill/resume from saved segments, and cross-origin redirect header stripping.
  - Existing tests (`DownloadPreferencesManagerTest`, `HttpDownloadUrlExtractorTest`, `StoragePreflightValidatorTest`, `RemoteDownloadManagerTest`) continue passing.
- **Release & R8 Verification:**
  - `./gradlew assembleMobileGoogleRelease assembleTvGoogleRelease assembleMobileFossDebug`
  - Verify R8 optimization/obfuscation/shrinking scores remain >80%.
- **Manual On-Device Verification (Mobile + Android TV):**
  - Multi-segment download of a >50 MB test file (observe 8 segments + work-stealing + SHA-256 match).
  - Non-range server fallback (chunked transfer).
  - Force-stop app mid-download → reopen → resume → verify intact file.
  - Refresh expired URL on paused/403 transfer → resume → verify intact file.
  - Concurrency cap (queue 5 files with limit 2) + priority promotion + Pause All / Resume All.
  - Live global & per-download speed cap change during active transfer.
  - Scheduler start/stop window + Wi-Fi/charging constraint pause & auto-resume.
  - Batch import (`.txt` + `[01-05]` sequence) + opt-in clipboard capture.
  - Auto-categorization + duplicate filename policies + MD5/SHA-256 verification.
  - Android TV full D-pad traversal verifying yellow focus highlight + dark text, accent-tinted checked/selected state when unfocused, bright white unfocused button text, and Colorblind Palette compatibility.
  - Settings Backup export/import confirming download preferences transfer while auth credentials are excluded.

---

## Risks & Mitigations
- **Risk: Disk fragmentation or I/O contention with 16 parallel `RandomAccessFile` writers** → *Mitigation:* Use buffered 64 KB writes per worker, pre-allocate or write directly to each segment's non-overlapping byte range in `.ufmpart`, and cap default connections at 8 (max 16).
- **Risk: Server rate-limiting or rejecting too many simultaneous connections (HTTP 429 / 503)** → *Mitigation:* Detect 429/503 on secondary segments, gracefully scale down active workers for that download without failing already-active segments, and apply exponential backoff.
- **Risk: Credential leakage in backups, logs, or cross-origin redirects** → *Mitigation:* Encrypt per-download headers/auth with `VaultCrypto` in Room (never in `ufm_download_prefs`), redact values in logs/UI, and strip `Authorization`/`Cookie` headers whenever a redirect changes scheme, host, or port.
- **Risk: Android 15 `dataSync` 6-hour FGS timeout & background FGS launch restrictions** → *Mitigation:* Keep existing `DownloadService.onTimeout()` safe pause + notification; use `WorkManager` for schedules and scope auto-resume to app open (avoiding background boot FGS launches).
- **Risk: TV D-pad focus jumping during frequent progress updates** → *Mitigation:* Keep `setHasStableIds(true)` and `PAYLOAD_PROGRESS` partial binding in `DownloadTransferAdapter`, throttle UI updates to `>= 400ms`, and avoid `notifyDataSetChanged()` during progress ticks.
- **Risk: Partial `.ufmpart` file left orphaned on failed cancel/delete** → *Mitigation:* Centralize cleanup in `DownloadTransferManager.cleanupIncompleteFiles()` covering `<file>`, `<file>.ufmpart`, `<file>.part`, and `.<file>.parts` with canonical path validation.
