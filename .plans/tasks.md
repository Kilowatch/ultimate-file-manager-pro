# Task List: IDM-Level Download Manager

## Setup
- [x] [T001] [P] Create Room entities in `app/src/main/java/za/kilowatch/ultimatefilemanager/download/db/DownloadEntity.kt` (`DownloadEntity`, `DownloadSegmentEntity` with cascade FK, `DownloadScheduleEntity`) — foundational schema for all persistence and multi-segment state
- [x] [T002] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/download/db/DownloadDao.kt` and `DownloadDatabase.kt` (`ufm_downloads.db`, version 1, singleton `getInstance(context)`) — persistence layer for queue, segments, and schedule
- [x] [T003] Extend `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadPreferencesManager.kt` with all new primitive IDM preferences (`defaultSegments = 8`, `minSplitSizeBytes = 2MB`, `maxConcurrentDownloads = 3`, `globalSpeedLimitBps`, `isSpeedLimitEnabled`, `autoRetryCount = 3`, `isAutoCategorizeEnabled = false`, `categoryRulesJson`, `duplicatePolicy = AUTO_RENAME`, `isClipboardCaptureEnabled = false`, `isAutoResumeOnOpen = false`, `requireCharging`, `lowBatteryThreshold`, `pauseOnRoaming`, `userAgentPreset`, `customUserAgent`) inside `ufm_download_prefs`

## Foundation
- [x] [T004] [P] Create pure-Kotlin `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadSpeedLimiter.kt` (thread-safe shared global + per-download token-bucket throttler with live cap updates, zero `android.util.Log`)
- [x] [T005] [P] Create pure-Kotlin `app/src/main/java/za/kilowatch/ultimatefilemanager/download/SegmentSplitter.kt` (initial range partitioning, 2 MB min-split guard, dynamic work-stealing bisection, RFC 5987 + quoted `Content-Disposition` filename parser, `ETag`/`Last-Modified` validator)
- [x] [T006] Create pure-Kotlin `app/src/main/java/za/kilowatch/ultimatefilemanager/download/BatchUrlExpander.kt` (multi-line paste, `.txt` parsing, `[01-10]` / `[1-100:2]` sequence expansion with per-line validation summary and 500-URL cap)
- [x] [T007] Create pure-Kotlin `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadCategoryMatcher.kt` (default extension-to-subfolder rules, customizable JSON serialization/deserialization, `Other` fallback)
- [x] [T008] Create pure-Kotlin `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadChecksumVerifier.kt` (streaming cancellable MD5 & SHA-256 computation + hash match comparison)
- [x] [T009] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadCredentialStore.kt` wrapping `VaultCrypto` (AES-256-GCM) for encrypting/decrypting per-download custom headers, Cookie, Referer, User-Agent, and Basic Auth, with log/UI redaction and cross-origin redirect header stripping
- [x] [T010] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadConstraintMonitor.kt` (monitors Wi-Fi, roaming/metered network, charging state, and battery level threshold, notifying `DownloadTransferManager` on transitions)
- [x] [T011] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadScheduleWorker.kt` (`CoroutineWorker` scheduling and triggering start/stop time windows via `WorkManager` `enqueueUniqueWork` for `ONCE`, `DAILY`, and `WEEKLY` schedules)

## Feature Implementation
- [x] [T012] [P] Upgrade `app/src/main/java/za/kilowatch/ultimatefilemanager/download/HttpDownloadEngine.kt` to multi-segment parallel HTTP/HTTPS engine (server probing, 1–16 worker threads, dynamic work-stealing, `.ufmpart` isolation + atomic rename, single-stream fallback on 200/unknown length, 416/`ETag` mismatch warning, 429/503 graceful scale-down, `DownloadSpeedLimiter`, `DownloadCredentialStore`, fixed pause/resume lifecycle, periodic segment-offset persistence callback)
- [x] [T013] Add `setDownloadSpeedLimit(bytesPerSec: Long)` to `app/src/main/java/za/kilowatch/ultimatefilemanager/download/TorrentEngine.kt` using `SettingsPack().downloadRateLimit(...)` so global speed limit coordinates cleanly with Torrent transfers
- [x] [T014] [P] Upgrade `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadTransferManager.kt` to Room-backed queue orchestrator (hydrate persisted transfers & segments on init, transition stale `DOWNLOADING` to `PAUSED` or auto-resume on app open, enforce `maxConcurrentDownloads`, priority + queue ordering, `pauseAll`/`resumeAll`/`retryAllFailed`, 3x exponential backoff auto-retry 5s/15s/45s, `refreshDownloadUrl`, global/per-item speed limits, batch enqueue, auto-categorization, duplicate policy handling, `DownloadConstraintMonitor` & `DownloadScheduleWorker` hooks, `.ufmpart` cleanup)
- [x] [T015] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadService.kt` to add **Pause All** and **Cancel All** notification actions via `PendingIntent`s handled in `onStartCommand` while preserving `FOREGROUND_SERVICE_TYPE_DATA_SYNC`, WakeLock/WifiLock, 500ms coalesced updates, and Android 15 `onTimeout()`
- [x] [T016] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` post-restore hook so restoring `ufm_download_prefs` triggers `DownloadTransferManager.reloadPreferences(context)` and reschedules `DownloadScheduleWorker`
- [x] [T017] Add all new translatable English strings for the IDM Download Manager, Download Settings, Scheduler, Batch Import, Details, Refresh URL, Checksum, Categories, and Constraints to `app/src/main/res/values/strings.xml` (and if any existing English string key is modified, delete that key from all non-English `app/src/main/res/values-*/strings.xml`)
- [x] [T018] Create custom view `app/src/main/java/za/kilowatch/ultimatefilemanager/download/SegmentedProgressView.kt` rendering per-segment progress bars with theme and Colorblind Palette contrast
- [x] [T019] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadSettingsActivity.kt`, `app/src/main/res/layout/activity_download_settings.xml`, and `app/src/main/res/layout/activity_download_settings_tv.xml` (single Activity, two layouts, `attachBaseContext(LocaleHelper.wrap)`, `EdgeToEdge.enable`, UFMStandard toolbars/spinners/scrollbars, TV 3-state focus/checked/unfocused styling) and register in `app/src/main/AndroidManifest.xml`
- [x] [T020] Create UFMStandard glass dialog layouts (mobile + TV pairs) for:
  - `dialog_download_details.xml` & `dialog_download_details_tv.xml`
  - `dialog_batch_download.xml` & `dialog_batch_download_tv.xml`
  - `dialog_download_scheduler.xml` & `dialog_download_scheduler_tv.xml`
  - `dialog_download_refresh_url.xml` & `dialog_download_refresh_url_tv.xml`
  - `dialog_download_checksum.xml` & `dialog_download_checksum_tv.xml`
  - `dialog_download_speed_limit.xml` & `dialog_download_speed_limit_tv.xml`
  - `dialog_download_category_rules.xml` & `dialog_download_category_rules_tv.xml`
- [x] [T021] Update existing Download Manager layouts (`activity_download_manager.xml`, `activity_download_manager_tv.xml`, `item_download_transfer.xml`, `item_download_transfer_tv.xml`, `dialog_direct_download.xml`, `dialog_direct_download_tv.xml`) for toolbar Speed Limit pill, Scheduler & Settings buttons, Batch button, Pause/Resume/Retry All bar, Search + Status/Category filter chips (TV `state_checked` 3-state styling), `SegmentedProgressView`, and collapsible Advanced Options in Add Download (fixing mobile `btnPasteClipboard` label)
- [x] [T022] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadTransferAdapter.kt` to bind `SegmentedProgressView`, connection count, priority badge, category tag, new transfer states, completed-item open vs. active/paused/failed details click, and overflow/long-press menu while preserving `setHasStableIds(true)` and `PAYLOAD_PROGRESS` for TV focus stability
- [x] [T023] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadManagerActivity.kt` to wire all new controls, filter/search bar, opt-in Clipboard URL capture, upgraded Add Download (Advanced Options), Batch Import (paste / `.txt` / wildcard), Scheduler dialog, Speed Limit pill dialog, Download Details dialog, Refresh URL dialog, Checksum Verification dialog, `DownloadSettingsActivity` launch, completed-file Open (`ProtectedFileOpener.openFile`) + Reveal in Folder, and full TV D-pad focus wiring
- [x] [T024] Verify any newly added `ic_*.xml` drawables (if any were needed beyond existing icons) are registered in `IconCustomizationManager.kt`, `IconCustomizationActivity.kt`, `IconPackExportActivity.kt`, and `strings.xml`, and verify no conflicting resource overrides exist in `app/src/foss/res/` or `app/src/tv/res/`

## Polish & Testing
- [x] [T025] Write pure-JUnit unit tests: `SegmentSplitterTest.kt`, `DownloadSpeedLimiterTest.kt`, `BatchUrlExpanderTest.kt`, `DownloadCategoryMatcherTest.kt`, and `DownloadChecksumVerifierTest.kt` under `app/src/test/java/za/kilowatch/ultimatefilemanager/download/`
- [x] [T026] [P] Write `HttpDownloadEngineMultiSegmentTest.kt` using a local loopback HTTP test server to verify 8-segment parallel download + work-stealing (SHA-256 byte-identical), 200 OK single-stream fallback, 416/`ETag` mismatch handling, 401/403 Refresh URL resume, pause/resume from persisted segments, and cross-origin redirect header stripping
- [x] [T027] Run download unit tests via `./gradlew :app:testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.download.*"` and ensure all new and existing download tests pass
- [x] [T028] Build variants one by one to verify compilation across Mobile, TV, Google, and FOSS (built `./gradlew assembleMobileGoogleDebug` per user instruction):
  - `./gradlew assembleMobileGoogleDebug`
  - `./gradlew assembleTvGoogleDebug`
  - `./gradlew assembleMobileFossDebug`
  - `./gradlew assembleMobileGoogleRelease`
- [x] [T029] Update `CHANGELOG.md` with a single batched entry under the current top version header (no version bump)
- [x] [T030] Run `python -u translate_strings.py verify` to sync translations (run by user; duplicate `download_state_queued` cleaned across all locales)
