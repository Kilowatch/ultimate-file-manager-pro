# Task List: Download Manager Resume Recovery & Force Recheck (Issue #105)

## Setup
- [x] [T001] [P] Add `torrentFilePriorities: String? = null` to `DownloadEntity` (`app/src/main/java/za/kilowatch/ultimatefilemanager/download/db/DownloadEntity.kt`) and add Room `MIGRATION_1_2` (`version = 2`, `ALTER TABLE downloads ADD COLUMN torrentFilePriorities TEXT`) in `DownloadDatabase.kt` — blocking schema update that preserves existing user download history without destructive migration.
- [x] [T002] Add new English string resources in `app/src/main/res/values/strings.xml` (`download_action_force_recheck`, `download_state_checking`, `download_state_checking_percent`, `download_state_verifying_hint`, `download_error_torrent_metadata_missing`, `download_error_target_folder_unavailable`) and confirm no conflicting overrides exist in `app/src/*/res/`.

## Foundation
- [x] [T003] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/download/HttpTransferRechecker.kt` (pure Kotlin, zero `android.util.Log` imports) implementing on-disk `targetFile` / `.ufmpart` inspection, sparse `SegmentSplitter.SegmentState` reconciliation, streaming checksum verification via `DownloadChecksumVerifier`, cancellation via `AtomicBoolean`, and sealed `RecheckOutcome`.
- [x] [T004] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/download/TorrentEngine.kt` to add `hasActiveHandle(id)`, `forceRecheck(id)`, `TorrentListener.onTorrentChecking(id, progressPercent)` and `onTorrentChecked(id, verifiedBytes, totalBytes, isComplete)`, report `CHECKING_FILES` / `CHECKING_RESUME_DATA` in `updateProgress()`, handle 100%-valid `TorrentCheckedAlert` via `handleTorrentFinished` (preserving zero-seeding), and save `fetchMagnetMetadata` `.torrent` files in persistent `filesDir/torrents`.
- [x] [T005] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/download/HttpDownloadEngine.kt` so `runSingleStreamFallback` emits periodic `onHttpSegmentsCheckpoint` callbacks every `CHECKPOINT_INTERVAL_MS` (1.5s) to prevent progress loss on low-RAM kills.

## Feature Implementation
- [x] [T006] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadTransferManager.kt` to:
  - Add `TransferState.CHECKING` (sort rank `5`) and `torrentFilePriorities` mapping in `TransferItem` / `toEntity()` / `hydrateFromDatabaseAsync()`.
  - Copy `.torrent` files into persistent `filesDir/torrents/<id>.torrent` on add and clean them up only in `removeTransfer` (retained on `COMPLETED` so Force Recheck works on completed torrents).
  - Throttle-persist torrent `downloadedBytes`/`totalBytes` in `onTorrentProgress` (≥ 2s or ≥ 1 MB delta) and add `flushProgressToDatabase()` for low-memory flushes.
  - Restore both `DOWNLOADING` and `CHECKING` as `PAUSED` during `hydrateFromDatabaseAsync()`, preserving `downloadedBytes`/`segments`, and apply `isAutoResumeOnOpen` to both HTTP and Torrents (when available).
  - Add `resumeOrReattachTorrent(context, item, isForceRecheck)` and wire it into `resumeTransfer`, `resumeAll`, `applyScheduleWindowStart`, and `handleConstraintChange`, surfacing `download_error_torrent_metadata_missing` if a legacy `.torrent` file is gone.
  - Implement idempotent, cancellable `forceRecheckTransfer(context, id)` for both BitTorrent/Magnet and Direct HTTP/HTTPS (using `HttpTransferRechecker` on a bounded background executor), clean Pause/Delete cancellation during `CHECKING`, and keep `DownloadService` alive while `CHECKING`.
- [x] [T007] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadService.kt` to override `onTrimMemory`, `onLowMemory`, and `onTaskRemoved` calling `DownloadTransferManager.flushProgressToDatabase()`, and include `TransferState.CHECKING` in active-transfer checks and foreground notification summaries.
- [x] [T008] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadTransferAdapter.kt` to render `TransferState.CHECKING` (`Checking… <N>%`, determinate progress bar, verifying hint, pause button to cancel recheck).
- [x] [T009] Update Mobile and Android TV dialog layouts (`dialog_transfer_action.xml`, `dialog_transfer_action_tv.xml`, `dialog_download_details.xml`, `dialog_download_details_tv.xml`) to add `btnActionForceRecheck` and `btnDetailsForceRecheck` following UFMStandard glass styling and Android TV Focused (yellow/Colorblind Palette + dark text), Selected/Checked, and Unfocused (frosted glass + bright white text) standards.
- [x] [T010] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadManagerActivity.kt` to wire `btnActionForceRecheck` (dismissing Action dialog on click) and `btnDetailsForceRecheck` (keeping Details dialog open with live `Checking… <N>%` progress), allow Force Recheck on all states except `CHECKING` (including `COMPLETED`), handle Pause during `CHECKING`, include `CHECKING` under the Active filter, and store picked `.torrent` URIs in `filesDir/torrents`.
- [x] [T011] [P] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/download/HttpTransferRecheckerTest.kt` (plain JUnit 4) covering complete files, SHA-256/MD5 checksum match & mismatch, sparse `.ufmpart` reconciliation, truncated `.ufmpart`, crash-before-rename promotion, externally deleted partials, non-range reset, unwritable folder error, and mid-recheck cancellation.

## Code Review
- [x] [T012] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval).

## Polish & Testing
- [x] [T013] Run unit test suite: `.\gradlew.bat testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.download.*"` and confirm all new and existing download tests pass.
- [x] [T014] Run debug builds one by one (never combined):
  - `.\gradlew.bat assembleMobileGoogleDebug`
  - `.\gradlew.bat assembleTvGoogleDebug`
  - `.\gradlew.bat assembleMobileFossDebug`
- [x] [T015] Update `CHANGELOG.md` with a single batched entry under the current top version header (no version bump).
- [x] [T016] Run `python -u translate_strings.py verify` to sync translations.
