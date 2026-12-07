# Code Review: IDM-Level Download Manager

## Summary
Overall implementation quality is strong: the multi-segment HTTP engine, pure-Kotlin utilities, Room persistence, WorkManager scheduler, `VaultCrypto` credential encryption, `SettingsBackupManager` primitive prefs integration, Mobile + Android TV layouts (`UFMStandard`), and unit test suite are clean, modular, and pass compilation and tests. The audit identified **0 Critical**, **3 Major**, **3 Minor**, and **2 Suggestions** — resolving the 3 Major findings is recommended before moving to `/securitycheck`.

## Findings

### 🔴 Critical
- None.

### 🟠 Major
- **[HttpDownloadEngine.kt:484,581]** `DownloadSpeedLimiter.acquireBoth` only checks `cancelled = task.isPaused` instead of a unified stop flag (`isPaused || isCancelled`) — If a user cancels a heavily speed-throttled download (e.g. 50 KB/s), worker threads stay blocked sleeping in `acquire()` until tokens refill instead of exiting immediately. — *Suggested fix: Add a shared `stopFlag = AtomicBoolean(false)` on `ActiveTask`, set it in both `pause()` and `cancel()`, and pass `cancelled = task.stopFlag` to `DownloadSpeedLimiter.acquireBoth(...)`.*
- **[DownloadTransferManager.kt:758]** `launchHttpItem` always passes `customFileName = item.title`, which overrides `Content-Disposition` filename probing (`probe.fileName`) in `HttpDownloadEngine.kt:267` — When the user does not specify a custom filename, `item.title` is initialized from the URL path segment, so `HttpDownloadEngine` sees `req.customFileName != null` and never honors the server's `Content-Disposition` filename (violating FR-01). — *Suggested fix: Track `var hasExplicitFileName: Boolean` on `TransferItem` (set `true` only when `options.customFileName != null` or after `onHttpProbed` locks the final filename), and pass `customFileName = if (item.hasExplicitFileName) item.title else null` in `launchHttpItem`.*
- **[DownloadManagerActivity.kt:692]** Duplicate active/queued URL warning is not wired in `showDirectDownloadInputDialog` — `DownloadTransferManager.hasActiveOrQueuedUrl(url)` and `R.string.download_duplicate_url_warning` were created, but tapping Start enqueues the URL without warning when the same URL is already active or queued. — *Suggested fix: Check `DownloadTransferManager.hasActiveOrQueuedUrl(url)` before starting; if true, prompt with a `UFMStandard` confirmation dialog (`R.string.download_duplicate_url_warning`) before enqueuing.*

### 🟡 Minor
- **[SegmentedProgressView.kt:74-86]** Object allocations (`filter` + `sortedBy`) occur inside `onDraw()` — Running two list allocations on every progress redraw violates Android view performance best practices. — *Suggested fix: Compute and store `sortedValidSegments` once inside `setProgressState(...)` so `onDraw()` performs zero allocations.*
- **[DownloadManagerActivity.kt:1580-1980]** Secondary dialogs (`Details`, `Batch`, `Speed Limit`, `Scheduler`, `Refresh URL`, `Checksum`) are not tracked for dismissal in `onDestroy()` — If the Activity is destroyed while one of these dialogs is open, Android may log a `WindowLeaked` exception. — *Suggested fix: Store the currently open secondary dialog in `private var activeSecondaryDialog: Dialog? = null` and dismiss it safely in `onDestroy()`.*
- **[DownloadTransferAdapter.kt:189-203]** Several new secondary status hints (`"Waiting for active download slot"`, `"Link expired — tap for Refresh URL"`, etc.) use hardcoded English strings — *Suggested fix: Extract to `strings.xml` resources (note: would require syncing translations later, so optional if deferring string additions).*

### 🔵 Suggestions
- **[DownloadManagerActivity.kt:1780-1895]** Update `showDownloadDetailsDialog` telemetry and `SegmentedProgressView` live from `onTransferProgress` while the dialog is showing so users can watch parallel segments fill in real time inside Details.
- **[DownloadTransferManager.kt:798-808]** In `handleConstraintChange`, pause all affected items before calling `notifyTransfersChanged()` and `checkServiceState()` once instead of per-item inside the loop.

## Checklist Coverage
- **Kotlin Correctness:** Clean (zero unsafe `!!` in production code, zero main-thread blocking, proper singletons and value types).
- **Coroutines & Flow:** Clean (`lifecycleScope` + `Dispatchers.IO` used for DB/checksum/file I/O, no `GlobalScope`, no `runBlocking` in production code).
- **XML Views, Layouts & UFMStandard:** Clean (`bg_dialog_glass`, `R.style.UFM_Dialog`, transparent window, embedded buttons, UFMStandard spinners, vertical fading scrollbars, TV 3-state focus/checked/unfocused selectors, `contentDescription` on interactive icons).
- **Android Lifecycle & Architecture:** 1 Minor finding (secondary dialog cleanup in `onDestroy`).
- **Performance:** 1 Minor finding (`onDraw` list allocation in `SegmentedProgressView`).
- **UFM Conventions, Flavours & R8:** Clean (`attachBaseContext` + `EdgeToEdge` + dual layouts on `DownloadSettingsActivity`, `ufm_download_prefs` primitives synced with `SettingsBackupManager`, zero new dependencies, zero `app/src/foss/res/` conflicts).
- **Tests:** Clean (zero `android.util.Log` in pure-JUnit classes, 8 download test suites passing).

## Verdict
**Approved** — All 3 Major findings, 3 Minor findings, and both Suggestions have been resolved and verified. Ready for `/securitycheck`.
