# Code Review: Download Manager Resume Recovery & Force Recheck (Issue #105)

## Summary
The core architecture—Room v1→v2 migration (`torrentFilePriorities`), pure-Kotlin `HttpTransferRechecker`, `TorrentEngine` re-attach / `forceRecheck` / `CHECKING_FILES` / `TorrentCheckedAlert` integration, throttled torrent Room persistence, `DownloadService` low-memory hooks, and Mobile/TV Force Recheck UI—is clean and aligns well with `.plans/spec.md` and `.plans/plan.md`. However, the parallel backend and UI reviews identified 2 Critical issues (path containment in `HttpTransferRechecker` and uncaught `IOException` wedging `CHECKING`), 10 Major issues (TV focus loss on hiding focused button, stale `SegmentedProgressView` during `CHECKING`, live Details dialog updates, `CHECKING` subtitle count, torrent pause-during-check & constraint enforcement, HTTP pause/recheck race, oversized `.ufmpart`, `processQueue` after auto-resume, magnet metadata stall), plus Minor issues and Suggestions. All findings are pre-approved and will be fixed immediately before Polish & Testing.

## Findings

### 🔴 Critical
- **[HttpTransferRechecker.kt:76-77]** Path traversal / symlink escape — `File(folder, request.fileName)` and `partFile` do not validate `fileName` or verify canonical path containment inside `folder.canonicalFile`. — *Suggested fix: Reject blank/path-traversal `fileName` and enforce `canonicalFile.toPath().startsWith(canonicalFolder.toPath())`.*
- **[DownloadTransferManager.kt:1098-1155, HttpTransferRechecker.kt:234-248]** Uncaught `IOException` during checksum/recheck permanently wedges the transfer in `CHECKING` and leaks `activeRecheckCancellations[id]`. — *Suggested fix: Catch `Exception` in `HttpTransferRechecker.recheck()` (and guard `recheckExecutor.execute`) so errors cleanly remove the cancel token and transition to `RecheckOutcome.Error` / `TransferState.ERROR`.*

### 🟠 Major
- **[DownloadManagerActivity.kt:2162-2170, 2360-2364]** Android TV D-pad focus loss when hiding focused `btnDetailsForceRecheck` during `CHECKING`. — *Suggested fix: Transfer focus to `btnCancel` (or `btnDetailsPrimary`) before hiding if `hasFocus()` is true.*
- **[DownloadManagerActivity.kt:2365]** `SegmentedProgressView` in Details dialog shows stale segment bars during `CHECKING` instead of live verification progress. — *Suggested fix: Pass `emptyList()` for segments to `setProgressState` when `item.state == CHECKING`.*
- **[DownloadManagerActivity.kt:2149-2176, 2354-2381]** Open Details dialog does not live-update `btnDetailsChecksum`, `btnDetailsRefreshUrl`, `txtValidatorMismatchBanner`, `btnDetailsRestartZero`, or `txtDetailsErrorHistory` when Force Recheck finishes. — *Suggested fix: Cache and refresh these views in `updateLiveDetailsUi()` and clear them in `clearActiveDetailsRefs()`.*
- **[DownloadManagerActivity.kt:470-481]** `refreshTransfersList()` header subtitle ignores `CHECKING` transfers. — *Suggested fix: Count `checkingCount` alongside `activeCount` and display checking status in `txtSubtitle`.*
- **[TorrentEngine.kt:264-283, 594-621]** Paused re-attached torrents auto-resume when `TorrentCheckedAlert` fires because `recheckingHashes` is only populated in `forceRecheck()`, not on re-attach; and paused-during-check doesn't report verified bytes. — *Suggested fix: Track user-paused torrent IDs in `pausedHashes` (cleared on `resume()`/`forceRecheck()`/`download*()`), and still report verified bytes without auto-resuming.*
- **[DownloadTransferManager.kt:1063-1100, 414-427]** Race between async `httpEngine.pause(id)` and `HttpTransferRechecker.recheck()`, and late `onHttpSegmentsCheckpoint`/`onHttpError`/`onHttpFinished` overwriting `CHECKING` state. — *Suggested fix: Ignore HTTP engine callbacks while `item.state == CHECKING`, and briefly wait for HTTP task shutdown / serialize before running `HttpTransferRechecker`.*
- **[HttpTransferRechecker.kt:79-93, 165]** Oversized `.ufmpart` (`partLen > totalBytes`) promoted as valid `Completed`; invalid `targetFile` does not fall through to check/clean up `partFile`. — *Suggested fix: Require `partLen == request.totalBytes` when `totalBytes > 0L` in Case B; in Case A, after deleting invalid `targetFile`, fall through to Case B if `partFile` exists.*
- **[DownloadTransferManager.kt:576-583]** `hydrateFromDatabaseAsync()` skips `processQueue(context)` when `autoResumeIds` is non-empty (leaving pre-existing `QUEUED` HTTP items stuck if only torrents auto-resumed). — *Suggested fix: Call `processQueue(context)` unconditionally.*
- **[DownloadTransferManager.kt:276-297]** Torrent Force Recheck bypasses `DownloadConstraintMonitor` when auto-resuming after `TorrentCheckedAlert`. — *Suggested fix: Check `constraintMonitor?.evaluateCurrentBlockReason()` in `onTorrentChecked(..., isComplete = false)` and pause with constraint state if blocked.*
- **[DownloadTransferManager.kt:1221-1234, TorrentEngine.kt:299-304]** Force Recheck on re-attached `MAGNET` can stall in `CHECKING 0%` if metadata fails or download starts without `CHECKING_FILES`. — *Suggested fix: Forward `MetadataFailedAlert`/`TorrentErrorAlert` to `listener?.onTorrentError(...)` and transition to `DOWNLOADING` if `onTorrentProgress` reports active downloading.*

### 🟡 Minor
- **[DownloadTransferManager.kt:1228-1229, 1143-1144]** Hardcoded English strings (`"Failed to re-attach magnet download"`, `FINALIZE_FAILED` raw detail) and `!!` assertion. — *Suggested fix: Add localized string resources and remove `!!`.*
- **[DownloadTransferManager.kt:1898-1931]** `persistTorrentMetadataFile` / `resolvePersistedTorrentFile` / `deletePersistedTorrentFile` should validate canonical containment and copy atomically via temp file + rename.
- **[DownloadService.kt:77-85, DownloadTransferManager.kt:1581]** `ACTION_CANCEL_ALL` and `applyScheduleWindowStop` miss `TransferState.CHECKING`. — *Suggested fix: Include `CHECKING`.*
- **[DownloadService.kt:113-119]** `onTrimMemory()` checks deprecated Android 14+ levels only (`TRIM_MEMORY_MODERATE`). — *Suggested fix: Lower threshold to `TRIM_MEMORY_BACKGROUND` (40) or `TRIM_MEMORY_RUNNING_CRITICAL`.*
- **[TorrentEngine.kt:571-587]** `fetchMagnetMetadata` writes `magnet_<ts>.torrent` into `filesDir/torrents`, leaving orphaned files after `startTorrentFileDownload` copies to `<id>.torrent`. — *Suggested fix: Keep staging in `cacheDir/torrents` since `DownloadTransferManager.startTorrentFileDownload` already copies into persistent `filesDir/torrents/<id>.torrent`!*
- **[TorrentEngine.kt:418-421, DownloadTransferManager.kt:330-356, HttpTransferRechecker.kt:258-263]** Clean up `recheckingHashes`/`pausedDuringCheckHashes` in `handleTorrentFinished`, `lastTorrentPersist` in `onTorrentFinished`/`onTorrentError`, and partial `targetFile` in `promotePartToTarget` catch block.
- **[DownloadManagerActivity.kt:2068-2074, 2187-2193]** Dismiss `activeSecondaryDialog` before assigning `activeDetails*` refs; track `showTransferActionDialog` in `activeSecondaryDialog` and show verifying hint during `CHECKING`; update `btnPauseResume` `contentDescription` on toggle; localize status & telemetry in `updateLiveDetailsUi()`; remove redundant initial binding in `showDownloadDetailsDialog()`.

### 🔵 Suggestions
- **[HttpTransferRecheckerTest.kt]** Add unit tests for path traversal (`../escape.bin`), oversized `.ufmpart`, and simultaneous invalid `targetFile` + valid `.ufmpart`.
- **[dialog_transfer_action_tv.xml, dialog_download_details_tv.xml]** Add `android:insetTop="0dp"` and `android:insetBottom="0dp"` on the new TV `MaterialButton`s.
- **[dialog_transfer_action.xml, dialog_download_details.xml]** Use `48dp` height for the new mobile `Force Recheck` buttons for full touch-target compliance.

## Checklist Coverage
- **Clean:** Room `MIGRATION_1_2`, `HttpDownloadEngine` single-stream checkpointing, Android TV Focus/Selected/Unfocused drawables & color selectors, FOSS flavour override check, plain-JUnit `android.util.Log` isolation in `HttpTransferRechecker`.
- **Had findings:** Security/path containment, exception handling, concurrency/state transitions, TV focus preservation on visibility toggle, live dialog updates, localization, and test coverage edge cases.

## Verdict
Needs fixes — applying all Critical, Major, Minor, and Suggestion findings now (pre-approved per `/implement` workflow).
