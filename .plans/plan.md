# Implementation Plan: Download Manager Resume Recovery & Force Recheck (Issue #105)

## Goals
Resolve [GitHub Issue #105](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/105) and satisfy every Success Criterion in [spec.md](file:///F:/Share/UFM/.plans/spec.md):
- Persist BitTorrent/Magnet and Direct HTTP/HTTPS download progress reliably so reopening the Download Manager after an OS/low-RAM kill displays accurate downloaded progress in a stopped/paused state (never 0% or stuck in `DOWNLOADING` at 0 B/s).
- Make **Resume** reliably re-attach and continue both BitTorrent/Magnet and Direct HTTP/HTTPS downloads from existing on-disk data across process death.
- Provide a **Force Recheck** action for both BitTorrent/Magnet and Direct HTTP/HTTPS downloads in both the item action/overflow dialog and the Transfer Details dialog on Mobile and Android TV, displaying a `Checking…` state, verifying on-disk data with bounded low-RAM I/O, updating progress, and automatically resuming missing/corrupted parts (or marking `COMPLETED` if 100% valid).
- Meet Android TV Focused, Selected/Checked (unfocused), and Unfocused readability standards (respecting Colorblind Palette) and zero-ANR / off-main-thread requirements across all store flavours (`google`, `amazon`, `foss`).

---

## Root Cause Analysis (Verified in Codebase)
1. **Torrent progress lost on low-RAM kill:** `DownloadTransferManager.onTorrentProgress` (`DownloadTransferManager.kt:212-235`) updates only in-memory `TransferItem` fields and never persists `downloadedBytes` to Room. `DownloadService.kt` also does not override `onTrimMemory`, `onLowMemory`, or `onTaskRemoved`, so no emergency flush occurs before Android terminates the process.
2. **Torrent Resume fails silently after process death:** `DownloadTransferManager.resumeTransfer` (`DownloadTransferManager.kt:955-1002`), `resumeAll`, `applyScheduleWindowStart`, and `handleConstraintChange` only call `torrentEngine?.resume(id)` without checking whether the handle exists in the newly initialized `SessionManager`. After process death, `TorrentEngine.resume(id)` (`TorrentEngine.kt:543-556`) looks up an empty `activeHashes` map and gets `null` from `sessionManager.find(sha1)`, becoming a silent no-op while the item stays stuck in `DOWNLOADING` at 0 B/s.
3. **Ephemeral `.torrent` storage & unpersisted file priorities:** `.torrent` files are cached in `context.cacheDir` (`TorrentEngine.kt:509`, `DownloadTransferManager.kt:903`, `DownloadManagerActivity.kt:506`), which Android can evict under low-RAM/low-storage pressure, and selective `filePriorities` live only in an in-memory map (`TorrentEngine.kt:61`).
4. **HTTP single-stream fallback checkpoint gap:** `HttpDownloadEngine.runSingleStreamFallback` (`HttpDownloadEngine.kt:483-490, 775-872`) stops `tickerThread` before streaming and never invokes `onHttpSegmentsCheckpoint` mid-stream.
5. **No Force Recheck or `CHECKING` state:** `TransferState` has no `CHECKING` state; `TorrentEngine` has no `forceRecheck()` or `CHECKING_FILES` / `TorrentCheckedAlert` listener callbacks; HTTP has no on-disk `.ufmpart`/segment/checksum rechecker; and neither Mobile nor TV UI exposes Force Recheck.

---

## Architecture Overview

```mermaid
flowchart TD
    A[User opens DownloadManagerActivity after low-RAM kill] --> B[hydrateFromDatabaseAsync]
    B --> C[Restore DOWNLOADING / CHECKING -> PAUSED<br/>Preserve persisted downloadedBytes & segments]
    C --> D{User Action}
    D -->|Tap Resume| E{Transfer Type}
    E -->|TORRENT / MAGNET| F{TorrentEngine has live handle?}
    F -->|Yes| G[torrentEngine.resume]
    F -->|No| H[Re-attach from filesDir/torrents/*.torrent or Magnet URI<br/>Restore saved file priorities]
    H --> I[libtorrent checks existing files -> resumes missing pieces]
    E -->|DIRECT_HTTP| J[Verify partFile / segments -> HttpDownloadEngine.startOrResumeDownload]

    D -->|Tap Force Recheck| K[forceRecheckTransfer idempotency guard]
    K --> L[Set state = CHECKING, pause active transfer if running]
    L --> M{Transfer Type}
    M -->|TORRENT / MAGNET| N[handle.forceRecheck or re-attach without fast-resume]
    N --> O[CHECKING_FILES progress -> TorrentCheckedAlert]
    O -->|100% valid| P[Mark COMPLETED & eject from swarm]
    O -->|Incomplete| Q[Update verified bytes & auto-resume]
    M -->|DIRECT_HTTP| R[HttpTransferRechecker on background executor]
    R --> S[Inspect targetFile / .ufmpart / sparse segments / optional checksum]
    S -->|Complete & valid| P
    S -->|Missing/truncated/corrupt| T[Reconcile segments & bytes -> auto-resume]
```

### Key Architectural Decisions
1. **Persistent `.torrent` storage:** Copy added `.torrent` files into `File(context.filesDir, "torrents/<id>.torrent")` so they survive cache eviction under low-RAM conditions. Keep the persisted `.torrent` file until the transfer is deleted (`removeTransfer`) so Force Recheck also works on `COMPLETED` torrent items.
2. **Room Schema Migration (v1 → v2):** Add nullable `torrentFilePriorities: String? = null` to `DownloadEntity` with an explicit `Migration(1, 2)` (`ALTER TABLE downloads ADD COLUMN torrentFilePriorities TEXT`) in `DownloadDatabase.kt` so existing users' download history is preserved without destructive migration.
3. **Throttled Torrent Checkpointing + Low-Memory Flush:** Persist torrent `downloadedBytes`/`totalBytes` in `DownloadTransferManager.onTorrentProgress` at most once every `2,000 ms` (or on ≥ 1 MB delta) per transfer on `dbExecutor`. Add `DownloadTransferManager.flushProgressToDatabase()` invoked from `DownloadService.onTrimMemory` (critical/complete levels), `onLowMemory`, and `onTaskRemoved`.
4. **Pure-Kotlin `HttpTransferRechecker`:** Isolate HTTP on-disk file, sparse `.ufmpart` segment reconciliation, and streaming checksum verification into a pure helper class (zero `android.util.Log` calls) so it is thoroughly covered by plain JUnit 4 unit tests without Robolectric.
5. **Cancellation & Idempotency:** Track active rechecks in `DownloadTransferManager` (`activeRecheckCancellations: ConcurrentHashMap<String, AtomicBoolean>`). Rapid taps on Resume or Force Recheck are no-ops if already running; tapping Pause or Delete during `CHECKING` sets the cancellation flag (or pauses the torrent handle) and transitions cleanly out of `CHECKING`.
6. **Zero-Seeding Invariant Preserved:** If a torrent finishes verification at 100% valid pieces during Force Recheck or re-attach, `TorrentCheckedAlert` immediately triggers `handleTorrentFinished(handle)` to sever peer sockets and eject the torrent from the session without seeding.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/HttpTransferRechecker.kt` — Pure HTTP on-disk verification & segment reconciliation helper
- **What:** Verifies an HTTP/HTTPS transfer's on-disk files (`targetFile` and `<fileName>.ufmpart`), reconciles sparse `SegmentSplitter.SegmentState` offsets against actual file length, optionally runs streaming checksum verification via `DownloadChecksumVerifier`, and returns a sealed `RecheckOutcome` (`Completed`, `NeedsResume`, `Cancelled`, `Error`).
- **Key details:**
  - Zero `android.util.Log` imports (plain JUnit 4 testable).
  - Handles 4 cases:
    1. Target folder inaccessible/unmounted → `RecheckOutcome.Error`.
    2. `targetFile` exists: checks length against `totalBytes` (when known) and runs `DownloadChecksumVerifier.verify(...)` if `expectedChecksum` is set. Valid → `Completed`; invalid/truncated → deletes corrupt file, returns `NeedsResume(downloadedBytes = 0, segments = emptyList(), resetProgress = true)`.
    3. `partFile` (`.ufmpart`) exists: reconciles each `SegmentState` against `partFile.length()` (clamping `downloadedBytes` if `currentOffset > partLen`, downgrading incomplete `COMPLETED` segments to `PAUSED`). If all segments are `COMPLETED` and `partLen >= totalBytes`, verifies optional checksum and renames `.ufmpart` → `targetFile` (`Completed`). If `!supportsRange` or `segments.isEmpty()`, deletes `.ufmpart` and returns `NeedsResume` from 0. Otherwise returns `NeedsResume` with reconciled segments and recalculated `downloadedBytes`/`progressPercent`.
    4. Neither file exists → returns `NeedsResume(downloadedBytes = 0, segments = emptyList(), resetProgress = true)`.
  - Streams checksum verification in 64 KB chunks (`DownloadChecksumVerifier`) with `AtomicBoolean` cancellation and progress callback `(Int) -> Unit`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/download/HttpTransferRecheckerTest.kt` — Unit tests for HTTP Force Recheck
- **What:** Plain JUnit 4 tests using `TemporaryFolder` covering valid complete file, complete file with matching/mismatching SHA-256/MD5 checksum, truncated `.ufmpart` sparse segment reconciliation, crash-before-rename `.ufmpart` promotion, externally deleted partial file, non-range partial reset, inaccessible target folder, and mid-recheck cancellation.

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/db/DownloadEntity.kt` — Persist selective torrent file priorities
- **What:** Add `val torrentFilePriorities: String? = null` to `DownloadEntity` (compact comma-separated `Priority.swig()` integers, e.g. `"4,0,4"`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/db/DownloadDatabase.kt` — Safe Room v1 → v2 migration
- **What:** Bump `version = 2` and add `MIGRATION_1_2` (`ALTER TABLE downloads ADD COLUMN torrentFilePriorities TEXT`) via `.addMigrations(MIGRATION_1_2)` before `.fallbackToDestructiveMigration()` so existing user downloads are never wiped on upgrade.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/TorrentEngine.kt` — Re-attach, Force Recheck, `CHECKING_FILES` & `TorrentCheckedAlert` reporting
- **What:**
  - Extend `TorrentListener` with:
    - `fun onTorrentChecking(id: String, progressPercent: Int)`
    - `fun onTorrentChecked(id: String, verifiedBytes: Long, totalBytes: Long, isComplete: Boolean)`
  - Add `hasActiveHandle(id: String): Boolean` checking `activeHashes` and `sessionManager.find(Sha1Hash.parseHex(id))?.isValid == true`.
  - Add `forceRecheck(id: String): Boolean`: removes `id` from `finishingHashes`, adds `id` to `recheckingHashes`, and invokes `handle.forceRecheck()` (returning `false` if no active handle exists so `DownloadTransferManager` can re-attach from disk/magnet).
  - Add `reattachTorrentFile(torrentFile: File, saveDir: File, filePriorities: Array<Priority>?, forceRecheck: Boolean)` and `reattachMagnet(magnetUri: String, saveDir: File, forceRecheck: Boolean)` (or extend `startTorrentFile`/`startMagnet` with `isRecheck: Boolean = false`).
  - Update `fetchMagnetMetadata` (`TorrentEngine.kt:509`) to store fetched `.torrent` metadata in `File(context.filesDir, "torrents")` instead of `cacheDir`.
  - Update `TorrentCheckedAlert` (`TorrentEngine.kt:234-245`): inspect `handle.status()`; if `status.isFinished` (all wanted pieces verified), call `handleTorrentFinished(handle)` immediately (preserving zero-seeding). Otherwise report `listener?.onTorrentChecked(id, verifiedBytes, totalBytes, isComplete = false)`, clear `recheckingHashes`, inject trackers, unset `PAUSED`, and call `handle.resume()`.
  - Update `updateProgress()` (`TorrentEngine.kt:648-665`): when `status.state() == TorrentStatus.State.CHECKING_FILES || TorrentStatus.State.CHECKING_RESUME_DATA`, invoke `listener?.onTorrentChecking(id, (status.progress() * 100f).toInt().coerceIn(0, 100))` instead of `onTorrentProgress`.
  - Update `pause(id)`: if `id` was in `recheckingHashes`, clear it so cancelling a recheck pauses cleanly.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/HttpDownloadEngine.kt` — Single-stream fallback checkpointing
- **What:** In `runSingleStreamFallback` (`HttpDownloadEngine.kt:775-872`), track `lastCheckpointMs` and invoke `listener?.onHttpSegmentsCheckpoint(req.id, listOf(fallbackSegment), totalRead)` every `CHECKPOINT_INTERVAL_MS` (1.5s) so non-range / 200-OK fallback downloads also persist progress before a low-RAM kill.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadTransferManager.kt` — Recovery, checkpointing, torrent re-attach, and Force Recheck orchestration
- **What:**
  - Add `CHECKING` to `TransferState` (sort rank `5` in `stateSortRank`).
  - Add `var torrentFilePriorities: List<Int>? = null` to `TransferItem`, mapped in `toEntity()` and `hydrateFromDatabaseAsync()`.
  - **Torrent persistence:** In `startTorrentFileDownload`, copy source `.torrent` file into persistent `File(appCtx.filesDir, "torrents/${id}.torrent")` and store that persistent path in `sourceUriOrUrl` (falling back gracefully if already in `filesDir/torrents`). Clean up `filesDir/torrents/${id}.torrent` in `removeTransfer` (keep on `onTorrentFinished` so Force Recheck remains functional on `COMPLETED` torrent items).
  - **Throttled torrent progress persistence:** Track `lastTorrentPersistMap: ConcurrentHashMap<String, Pair<Long, Long>>` (timestamp, bytes). In `onTorrentProgress`, persist to Room when `>= 2_000 ms` elapsed or `>= 1 MB` downloaded since last persist.
  - **Low-memory flush:** Add `flushProgressToDatabase()` which snapshots all `DOWNLOADING` and `CHECKING` items and persists their current `downloadedBytes`, `totalBytes`, and `segments` synchronously/immediately on `dbExecutor`.
  - **Hydration (`hydrateFromDatabaseAsync`):** Restore both `TransferState.DOWNLOADING` and `TransferState.CHECKING` as `TransferState.PAUSED` (updating Room immediately) with `speedBytesPerSec = 0L`, `etaSeconds = 0L`, `activeConnections = 0`, preserving `downloadedBytes`, `totalBytes`, `progressPercent`, and `segments`. If `DownloadPreferencesManager.isAutoResumeOnOpen(context)` is enabled, queue interrupted `DIRECT_HTTP` and (when `TorrentEngineAvailability.isAvailable()`) `TORRENT`/`MAGNET` transfers for auto-resume; otherwise leave them `PAUSED` until the user taps Resume.
  - **Reliable Torrent Resume:** Add helper `resumeOrReattachTorrent(context, item, isForceRecheck)`:
    - Checks `TorrentEngineAvailability.isAvailable()`.
    - Validates `item.targetFolder` exists/is writable (attempting `mkdirs()` if needed; otherwise sets `ERROR` with clear message).
    - If `torrentEngine.hasActiveHandle(item.id)` is true: calls `forceRecheck(item.id)` (if recheck) or `resume(item.id)` (if normal resume).
    - If no active handle exists:
      - `TORRENT`: resolves persisted `.torrent` file (`File(item.sourceUriOrUrl)` or `File(appCtx.filesDir, "torrents/${item.id}.torrent")`). If missing, transitions to `ERROR` with `R.string.download_error_torrent_metadata_missing`. If found, re-attaches via `torrentEngine.startTorrentFile(...)` with persisted `torrentFilePriorities`.
      - `MAGNET`: re-attaches via `torrentEngine.startMagnet(item.sourceUriOrUrl, item.targetFolder)`.
    - Use `resumeOrReattachTorrent` from `resumeTransfer`, `resumeAll`, `applyScheduleWindowStart`, and `handleConstraintChange`.
  - **Force Recheck orchestration:** Add `forceRecheckTransfer(context: Context, id: String)`:
    - Idempotent: if `item.state == TransferState.CHECKING` or `activeRecheckCancellations.containsKey(id)`, return immediately.
    - Cancels any pending retry (`cancelPendingRetry(id)`).
    - Sets `item.state = TransferState.CHECKING`, `item.speedBytesPerSec = 0L`, `item.etaSeconds = 0L`, `item.errorMessage = null`, persists, notifies listeners, and ensures `DownloadService` is running.
    - For `TORRENT` / `MAGNET`: calls `resumeOrReattachTorrent(context, item, isForceRecheck = true)`. Handles `onTorrentChecking` (updates `progressPercent` and notifies progress) and `onTorrentChecked` (updates `downloadedBytes`, `totalBytes`, `progressPercent`, persists to Room, and transitions to `DOWNLOADING` when `!isComplete` or `COMPLETED` when `isComplete`).
    - For `DIRECT_HTTP`: if currently `DOWNLOADING`, pauses `httpEngine?.pause(id)` first; submits a cancellable job to `recheckExecutor` invoking `HttpTransferRechecker.recheck(...)` with progress updates; on completion:
      - `Completed` → marks `COMPLETED`, sets `downloadedBytes`/`totalBytes`/`progressPercent = 100`/`computedChecksum`/`completedAt`, persists, notifies.
      - `NeedsResume` → updates `segments`, `downloadedBytes`, `progressPercent`, persists, and automatically invokes `resumeTransfer(context, id)`.
      - `Cancelled` → sets `PAUSED`, persists, notifies.
      - `Error` → sets `ERROR` with message, appends error history, persists, notifies.
  - **Cancel/Pause during `CHECKING`:** Update `pauseTransferWithReason` and `removeTransfer` so if `item.state == TransferState.CHECKING`, it flips the HTTP cancellation `AtomicBoolean` (or pauses the torrent handle), transitions to `PAUSED`, and notifies listeners cleanly.
  - **Service keep-alive:** Update `checkServiceState` to treat `TransferState.CHECKING` as active alongside `DOWNLOADING`/`QUEUED` so the foreground service stays alive while verifying large files.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadService.kt` — Low-RAM flush & `CHECKING` notification support
- **What:**
  - Override `onTrimMemory(level: Int)` (on `TRIM_MEMORY_RUNNING_CRITICAL`, `TRIM_MEMORY_COMPLETE`, `TRIM_MEMORY_MODERATE`), `onLowMemory()`, and `onTaskRemoved(rootIntent: Intent?)` to call `DownloadTransferManager.flushProgressToDatabase()`.
  - Include `TransferState.CHECKING` in active-transfer checks / foreground notification summary so users see verification progress in the notification shade and the service does not stop prematurely during a recheck.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadTransferAdapter.kt` — Render `CHECKING` state
- **What:**
  - Handle `TransferState.CHECKING` in `bindProgressOnly` and `bind`:
    - `txtTransferPercent` shows `"${item.progressPercent}%"`.
    - `txtTransferSizeSpeed` shows localized `"Checking… (${item.progressPercent}%)"` (using `@string/download_state_checking_percent` or `@string/download_state_checking`).
    - `txtTransferEtaPeers` shows `"Verifying downloaded data…"` (`@string/download_state_verifying_hint`).
    - `progressTransfer` shows determinate verification progress (hiding `segmentedProgressTransfer` during `CHECKING` so verification progress is unmistakable).
    - `btnTransferPauseResume` remains visible with `ic_pause` so the user can cancel/pause an in-progress Force Recheck.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadManagerActivity.kt` — Wire Force Recheck in Action Dialog & Details Dialog
- **What:**
  - Update `cacheTorrentUri` (`DownloadManagerActivity.kt:499-507`) to store in `File(filesDir, "torrents")` instead of `cacheDir` (or rely on `DownloadTransferManager` copying into `filesDir/torrents`).
  - Update `btnTransferPauseResume` click handler (`lines 296-309`) so tapping Pause while `item.state == CHECKING` calls `DownloadTransferManager.pauseTransfer(item.id)`.
  - Update `spinnerStatusFilter` (`lines 438-446`): include `TransferState.CHECKING` in index `1` (Active).
  - Update `showTransferActionDialog` (`lines 1457-1604`):
    - Bind new `btnActionForceRecheck`: visible when `item.state != TransferState.CHECKING`, hidden/disabled while `CHECKING`.
    - Clicking it checks `TorrentEngineAvailability.isAvailable()` for non-HTTP items (showing `showTorrentUnavailableDialog()` if unavailable), otherwise calls `DownloadTransferManager.forceRecheckTransfer(this, item.id)` and dismisses the dialog.
    - Show localized `Checking…` in `txtActionStatus` when `item.state == CHECKING`.
  - Update `showDownloadDetailsDialog` & `updateLiveDetailsUi` (`lines 1995-2140, 2299-2325`):
    - Bind new `btnDetailsForceRecheck`: visible when `item.state != TransferState.CHECKING`; clicking checks torrent availability (for non-HTTP) and invokes `DownloadTransferManager.forceRecheckTransfer(this, item.id)`.
    - Update `updateLiveDetailsUi` to display localized `Checking… • <N>%` and disable/hide `btnDetailsForceRecheck` while `CHECKING`.

### Layouts (Mobile & Android TV pairs — zero `foss`/`tv` resource overrides exist)
- `app/src/main/res/layout/dialog_transfer_action.xml` — Add `btnActionForceRecheck` (`MaterialButton`, `Widget.Material3Expressive.Button.TonalButton`, `ic_refresh` / `ic_verified_check` existing icon, `mobile_glass_card` + `mobile_glass_stroke`, `46dp` height, placed between `btnActionPauseResume` and `btnActionOpenFolder`).
- `app/src/main/res/layout/dialog_transfer_action_tv.xml` — Add `btnActionForceRecheck` (`MaterialButton`, `48dp` height, `android:background="@drawable/selector_tv_button"`, `app:backgroundTint="@null"`, `android:textColor="@color/tv_button_text_selector"`, `android:focusable="true"` — meets Focused yellow/Colorblind Palette + dark text and Unfocused frosted glass + bright white text standards).
- `app/src/main/res/layout/dialog_download_details.xml` — Add `btnDetailsForceRecheck` (`MaterialButton`, `Widget.Material3Expressive.Button.TonalButton`, matching `btnDetailsRefreshUrl` / `btnDetailsChecksum` styling).
- `app/src/main/res/layout/dialog_download_details_tv.xml` — Add `btnDetailsForceRecheck` (`MaterialButton`, `Widget.Material3.Button`, `android:background="@drawable/selector_tv_button"`, `app:backgroundTint="@null"`, `android:textColor="@color/tv_button_text_selector"`, `android:focusable="true"`).

### `app/src/main/res/values/strings.xml` — New localized strings
- **What:** Add new English strings (no existing English strings modified, so no stale translation deletions required; run `python -u translate_strings.py verify` during implementation):
  - `download_action_force_recheck` (`Force Recheck`)
  - `download_state_checking` (`Checking…`)
  - `download_state_checking_percent` (`Checking… %1$d%%`)
  - `download_state_verifying_hint` (`Verifying downloaded data…`)
  - `download_error_torrent_metadata_missing` (`Torrent metadata file is missing. Re-add the torrent file or magnet link to resume.`)
  - `download_error_target_folder_unavailable` (`Download folder is unavailable or not writable.`)

---

## Data Model
- **`DownloadEntity` (`downloads` table, Room DB `ufm_downloads.db` v1 → v2):**
  - New nullable column: `torrentFilePriorities: String? = null`
  - Migration: `MIGRATION_1_2` executes `ALTER TABLE downloads ADD COLUMN torrentFilePriorities TEXT`.
- **`DownloadTransferManager.TransferState`:**
  - New enum value: `CHECKING` (persisted as `"CHECKING"` while running; hydrated back to `PAUSED` if the process dies mid-recheck).

---

## Dependencies
- No new third-party dependencies. Uses existing `libtorrent4j`, `androidx.room`, `DownloadChecksumVerifier`, and `SegmentSplitter`.

---

## Test Plan

### Automated Unit Tests
Run via:
```powershell
.\gradlew.bat testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.download.*"
```
1. **`HttpTransferRecheckerTest` (new, plain JUnit 4):**
   - Complete `targetFile` matching `totalBytes` (no checksum) → `Completed`.
   - Complete `targetFile` with matching SHA-256 / MD5 checksum → `Completed` with `computedChecksum`.
   - Complete `targetFile` with mismatched checksum → deletes corrupt file, returns `NeedsResume` from byte 0.
   - Sparse `.ufmpart` with valid partial segments → returns `NeedsResume` preserving accurate `downloadedBytes` and `segments`.
   - Truncated `.ufmpart` (file length < recorded segment `currentOffset`) → clamps segment `downloadedBytes`, downgrades `COMPLETED` segment to `PAUSED`, returns `NeedsResume`.
   - Crash-before-rename `.ufmpart` (all segments `COMPLETED`, length matches `totalBytes`, valid checksum) → promotes `.ufmpart` to `targetFile`, returns `Completed`.
   - Externally deleted `.ufmpart` and `targetFile` → returns `NeedsResume` reset to 0%.
   - Non-range partial `.ufmpart` → deletes `.ufmpart`, returns `NeedsResume` reset to 0%.
   - Unwritable/missing target folder → returns `Error`.
   - Mid-recheck cancellation via `AtomicBoolean` → returns `Cancelled` without modifying files.
2. **Existing download unit tests:** Verify `HttpDownloadEngineMultiSegmentTest`, `SegmentSplitterTest`, `DownloadChecksumVerifierTest`, `TorrentEngineAvailabilityTest`, `TorrentFileNodeTest` all remain green.

### Build Verification
- Compile debug builds across flavours/form factors:
  - `.\gradlew.bat assembleMobileGoogleDebug`
  - `.\gradlew.bat assembleTvGoogleDebug`
  - `.\gradlew.bat assembleMobileFossDebug`

### Manual Verification (Mobile & Android TV)
1. **Low-RAM / Process-Kill Recovery (Torrent & HTTP):**
   - Start a large HTTP download and a BitTorrent/Magnet download; let both reach ~20–40%.
   - Force-stop / kill the app process (`adb shell am kill` or `adb shell am force-stop za.kilowatch.ultimatefilemanager`).
   - Reopen Download Manager → verify both transfers show their real downloaded progress (not 0%) and are in `Paused` state.
   - Tap **Resume** on each → verify both resume downloading from the existing progress without restarting from 0%.
2. **Force Recheck (Action Dialog & Details Dialog):**
   - Trigger **Force Recheck** from the item overflow/action dialog and from the Transfer Details dialog for both HTTP and BitTorrent downloads.
   - Verify `Checking…` state and progress appear, then missing/corrupted parts automatically resume (or already-complete valid files transition directly to `Completed`).
   - Verify cancelling/pausing mid-recheck transitions cleanly to `Paused`.
3. **Android TV D-pad & Readability Verification:**
   - Open Transfer Action dialog and Transfer Details dialog on Android TV.
   - Verify `Force Recheck` button displays standard yellow focus highlight (respecting Colorblind Palette) with dark text when focused, and frosted glass with bright white text when unfocused.

---

## Risks & Mitigations
- **Risk:** Room v1 → v2 schema bump wipes existing user downloads if `fallbackToDestructiveMigration()` triggers.
  - **Mitigation:** Provide explicit `MIGRATION_1_2` (`ALTER TABLE downloads ADD COLUMN torrentFilePriorities TEXT`) and register it with `.addMigrations(MIGRATION_1_2)`.
- **Risk:** High-frequency Room writes from `onTorrentProgress` could cause I/O contention or ANRs.
  - **Mitigation:** Throttle torrent DB persistence to ≥ 2,000 ms or ≥ 1 MB delta per transfer, and execute all DB writes asynchronously on `dbExecutor`.
- **Risk:** Calling `handle.forceRecheck()` on a torrent that is already 100% complete could accidentally trigger seeding if not intercepted.
  - **Mitigation:** In `TorrentCheckedAlert`, check `handle.status().isFinished` before resuming; if finished, immediately call `handleTorrentFinished(handle)` to pause and eject from the swarm (preserving zero-seeding).
- **Risk:** Legacy `.torrent` transfers created before this fix may have `sourceUriOrUrl` pointing to an evicted `cacheDir` file.
  - **Mitigation:** Gracefully check file existence on resume/recheck and surface a clear actionable error (`download_error_torrent_metadata_missing`) rather than crashing or hanging in `DOWNLOADING`.
- **Risk:** Plain JUnit 4 tests fail if `HttpTransferRechecker` calls `android.util.Log`.
  - **Mitigation:** Keep `HttpTransferRechecker` completely free of `android.util.Log` imports.
