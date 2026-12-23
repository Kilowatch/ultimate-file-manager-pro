# Implementation Plan: Background Tasks View Page

## Goals
Deliver the unified **Background Tasks** view page specified in `.plans/spec.md` (GitHub issue [#95](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/95)) across **Mobile and Android TV**, all store flavours (**Google Play, Amazon, FOSS**), and all three browser modes (**Standalone, Tabbed, Twin Window**):
- Single unified list aggregating **Copy, Move, Delete, Extract, Compress, Network/Cloud/FTP/SMB transfers, HTTP/file downloads, and Vault encrypt/decrypt** operations.
- Concurrent execution with independent per-task **Pause / Resume / Cancel / Retry / Dismiss** and bulk **Pause All / Resume All / Cancel All / Clear History** controls.
- Non-blocking per-task **Conflict Resolution** (`WAITING_CONFLICT`) with **Overwrite / Skip / Rename (Keep Both)**, **Apply to all**, and **Cancel task**.
- Persistent ongoing foreground notifications with quick actions and tap-to-open directly into `BackgroundTasksActivity` (plus graceful fallback when `POST_NOTIFICATIONS` is denied).
- New dedicated **Background Tasks** section in Settings on both Mobile and Android TV.
- Full Android TV **Focused**, **Selected/Checked (Unfocused)**, and **Unfocused** readability compliance (Colorblind Palette-aware).
- Session-scoped retention of completed/failed/cancelled tasks with **Retry** (failed) and **Clear History**; no persistence across process restarts.

## Architecture Overview

```mermaid
flowchart TD
    subgraph Producers["Operation Producers (Application Scope)"]
        TM["TransferManager\n(Copy / Move / Network)"]
        ARC["ArchiveTaskRunner\n(Compress / Extract / Add)"]
        DEL["DeleteTaskRunner\n(Local / Network Delete)"]
        DL["DownloadTransferManager\n(HTTP / Torrent / Magnet)"]
        VLT["VaultTaskRunner\n(Encrypt / Decrypt / Mirror)"]
    end

    REG["BackgroundTaskRegistry\n(Singleton StateFlow + PauseGates + Conflict Queues)"]
    SVC["BackgroundTaskService\n(Foreground dataSync + Notifications + Wake/WifiLock)"]
    RCV["BackgroundTaskActionReceiver\n(Pause / Resume / Cancel Broadcasts)"]
    UI["BackgroundTasksActivity\n(Mobile + TV Layouts, Grouped RecyclerView)"]
    SET["SettingsActivity\n(New Background Tasks Section)"]

    TM --> REG
    ARC --> REG
    DEL --> REG
    DL <--> REG
    VLT --> REG

    REG --> SVC
    REG --> UI
    SVC --> RCV
    RCV --> REG
    SVC -- "Tap notification" --> UI
    SET -- "Open Background Tasks" --> UI
```

### Key Architectural Decisions
1. **Pure Kotlin State & Synchronization Layer (`tasks/BackgroundTaskModels.kt`, `BackgroundTaskPauseGate.kt`)**
   - Zero `android.util.Log` or Android framework dependencies so ordering, monotonic progress/ETA clamping, state transitions, and pause/resume/conflict gating can be thoroughly verified with plain JUnit tests (`android_util_log_breaks_plain_junit.md`).
2. **Process-Lifetime Registry (`tasks/BackgroundTaskRegistry.kt`)**
   - Single source of truth backed by `ConcurrentHashMap` and throttled `StateFlow<List<BackgroundTaskState>>` (~66ms coalescing for progress updates; immediate emission for status transitions).
   - Owns per-task `BackgroundTaskPauseGate` and `CompletableDeferred<BackgroundConflictDecision>` for non-blocking per-task conflicts.
   - Redacts titles, subtitles, destination paths, and current item names whenever `isVaultSensitive == true` before exposing them to notifications or non-secure UI surfaces (`SEC-§8.12`).
3. **Unified Foreground Service (`tasks/BackgroundTaskService.kt`) + Broadcast Receiver (`tasks/BackgroundTaskActionReceiver.kt`)**
   - Uses `foregroundServiceType="dataSync"`, matching `TransferService` and `DownloadService`, with a 6-hour WakeLock/WifiLock cap for Android 15 compliance.
   - Notification quick actions fire explicit broadcasts to `BackgroundTaskActionReceiver` (matching `DownloadActionReceiver`) to avoid Android 12+ background `startForegroundService()` restrictions.
   - While `BackgroundTaskService` owns the unified task notifications, `TransferService` remains available for external media-streaming keep-alive (`TransferManager.startStream` / `endStream`), and `DownloadService` can defer duplicate notification spam when desired (or keep its own listener synchronized cleanly — see Risks & Mitigations).
4. **Decouple Browser, Archive, Delete, and Vault Work from Activity `lifecycleScope`**
   - Launch long-running tasks on `UfmApplication.applicationScope` (`UfmApplication.kt:58`) so operations survive Activity recreation, switching browser tabs/modes, or navigating to `BackgroundTasksActivity`.
   - Fix `ArchiveManager`'s cooperative cancellation bug (`Thread.currentThread().isInterrupted` → `currentCoroutineContext().ensureActive()` and rethrowing `CancellationException` instead of wrapping it in `Result.failure`).
5. **Single Activity, Two Layouts**
   - `BackgroundTasksActivity` with `res/layout/activity_background_tasks.xml` (Mobile) and `res/layout/activity_background_tasks_tv.xml` (TV), following `LocaleHelper.wrap(newBase)` in `attachBaseContext`, `ThemeHelper.applyTheme(this)` before `super.onCreate`, `enableEdgeToEdge()` before `setContentView`, and TV safe-area insets.
6. **No New Third-Party Dependencies**
   - Uses existing Kotlin coroutines (`StateFlow`, `CompletableDeferred`, `Mutex`), AndroidX `RecyclerView`/`ListAdapter`/`DiffUtil`, Material3 cards/buttons, and existing UFM drawables/styles.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tasks/BackgroundTaskModels.kt`
- **What:** Pure Kotlin data model, ordering rules, progress/ETA sanitizer, and `BackgroundTaskPauseGate`.
- **Key details:**
  - `enum class BackgroundTaskType`: `COPY`, `MOVE`, `DELETE`, `EXTRACT`, `COMPRESS`, `NETWORK_UPLOAD`, `NETWORK_DOWNLOAD`, `NETWORK_COPY`, `NETWORK_MOVE`, `DOWNLOAD`, `VAULT_ENCRYPT`, `VAULT_DECRYPT`
  - `enum class BackgroundTaskStatus`: `RUNNING`, `PAUSING`, `PAUSED`, `WAITING_CONFLICT`, `COMPLETED`, `FAILED`, `CANCELLED`
  - `enum class TaskConflictAction`: `OVERWRITE`, `SKIP`, `KEEP_BOTH`, `CANCEL`
  - `data class BackgroundConflictInfo(val itemName: String, val isFolder: Boolean, val sourceSizeBytes: Long?, val destSizeBytes: Long?, val sourceModifiedMs: Long?, val destModifiedMs: Long?, val showApplyToAll: Boolean = true)`
  - `data class BackgroundConflictDecision(val action: TaskConflictAction, val applyToAll: Boolean)`
  - `data class BackgroundTaskState(...)`: id, type, title, subtitle, destinationLabel, status, `isVaultSensitive`, currentItemName, itemsProcessed, totalItems, bytesProcessed, totalBytes, indeterminate, speedBytesPerSec, etaMs, errorMessage, conflictInfo, `supportsPause`, `supportsResume`, `supportsRetry`, timestamps, and clamped `progressPercent` (`0..100`).
  - `object BackgroundTaskOrdering`: groups and sorts tasks (`WAITING_CONFLICT` → `RUNNING`/`PAUSING` → `PAUSED` → `COMPLETED`/`FAILED`/`CANCELLED`), tie-breaking by `updatedAtMs` descending.
  - `object BackgroundTaskProgressMath`: clamps percent `0..100`, rejects negative ETA, ensures monotonic bytes when total is known, marks `indeterminate` when total is `<= 0`.
  - `class BackgroundTaskPauseGate`: thread-safe cooperative pause/resume/cancel gate with `requestPause()`, `resume()`, `requestCancel()`, `isPaused`, `isPauseRequested`, `isCancelled`, and `suspend fun checkPoint(onPausedStateChanged: ((Boolean) -> Unit)? = null)`.
  - `sealed class BackgroundTaskListItem`: `Header(val group: TaskGroup, val count: Int)` | `Task(val state: BackgroundTaskState)` for grouped `RecyclerView`.
  - No `android.util.Log` imports.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tasks/BackgroundTaskRegistry.kt`
- **What:** Process-lifetime singleton managing active, paused, waiting-for-conflict, and session-history tasks.
- **Key details:**
  - `val tasks: StateFlow<List<BackgroundTaskState>>` (throttled ~66ms for progress updates; immediate on status/count/conflict transitions).
  - `register(type, title, subtitle, destinationLabel, isVaultSensitive, supportsPause, supportsResume, pauseGate, onCancel, onRetry): String`
  - `updateProgress(taskId, currentItemName, itemsProcessed, totalItems, bytesProcessed, totalBytes, indeterminate, speedBytesPerSec, etaMs)`
  - `awaitConflictResolution(taskId, conflictInfo): BackgroundConflictDecision` — sets status to `WAITING_CONFLICT`, notifies `BackgroundTaskService`, suspends until `resolveConflict(taskId, decision)` or cancellation.
  - `resolveConflict(taskId, decision)` — resumes task to `RUNNING` and completes the deferred.
  - `markPausing(taskId)`, `markPaused(taskId)`, `markResumed(taskId)`, `markCompleted(taskId)`, `markFailed(taskId, errorMessage)`, `markCancelled(taskId, reason)`.
  - Per-task controls: `pause(taskId)`, `resume(taskId)`, `cancel(taskId)`, `retry(taskId)`, `dismiss(taskId)`.
  - Bulk controls: `pauseAll()`, `resumeAll()`, `cancelAll()`, `clearHistory()`.
  - `summaryCounts(): TaskSummaryCounts` (active, paused, conflict, history) used by `SettingsActivity` subtitle and `BackgroundTaskService`.
  - `attachDownloadBridge()` called from `UfmApplication.onCreate()` to mirror `DownloadTransferManager` items into the registry via `TransferUpdateListener`.
  - Redaction helper `redactedForNotification(state: BackgroundTaskState)` returning generic Vault copy when `isVaultSensitive == true`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tasks/BackgroundTaskService.kt`
- **What:** Unbound `foregroundServiceType="dataSync"` service hosting persistent progress, pause, conflict, and summary notifications.
- **Key details:**
  - Channel: `CHANNEL_ID = "ufm_background_tasks"` (`IMPORTANCE_LOW`, `setShowBadge(false)`).
  - Notification IDs: `SUMMARY_NOTIFICATION_ID = 9950`, per-task conflict/attention IDs offset from `9960`.
  - Acquires `PARTIAL_WAKE_LOCK` (`"UFM:BackgroundTaskWakeLock"`) and `WifiLock` (`"UFM:BackgroundTaskWifiLock"`) with 6-hour timeout matching Android 15 `dataSync` cap.
  - Coalesced notification updates on a single-thread daemon executor (`ufm-bg-task-notif`, 400ms throttle unless state transition).
  - Uses `ProcessLifecycleOwner` foreground check when starting (matching `TransferService.start` / `DownloadTransferManager.startDownloadService`) and safely handles `ForegroundServiceStartNotAllowedException`.
  - Checks `POST_NOTIFICATIONS` permission on API 33+; if denied, skips posting silently while keeping tasks running (FR-19).
  - `onTimeout(startId, fgsType)`: stops foreground cleanly, requests pause on resumable tasks / cancels non-resumable tasks, posts timeout summary notification if permitted, calls `stopSelf()`.
  - Self-stops (`scheduleStopIfIdle(1000L)`) when no active/paused/conflict tasks remain.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tasks/BackgroundTaskActionReceiver.kt`
- **What:** Unexported `BroadcastReceiver` handling notification quick actions (`ACTION_PAUSE_TASK`, `ACTION_RESUME_TASK`, `ACTION_CANCEL_TASK`, `ACTION_PAUSE_ALL`, `ACTION_RESUME_ALL`, `ACTION_CANCEL_ALL`) and delegating directly to `BackgroundTaskRegistry`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tasks/BackgroundTasksActivity.kt`
- **What:** Unified Background Tasks view page (single Activity class, two layouts).
- **Key details:**
  - `attachBaseContext`: `super.attachBaseContext(LocaleHelper.wrap(newBase))`.
  - `onCreate`: `ThemeHelper.applyTheme(this)` before `super.onCreate(savedInstanceState)`; `enableEdgeToEdge()` before `setContentView(...)`; inset listener with `27dp` TV safe padding when `isTv`.
  - Switches `R.layout.activity_background_tasks_tv` vs `R.layout.activity_background_tasks` via `DeviceUtils.isTvDevice(this)`.
  - Supports `EXTRA_FOCUS_TASK_ID` to scroll/focus the tapped notification's task and auto-open conflict dialog if it is `WAITING_CONFLICT`.
  - Collects `BackgroundTaskRegistry.tasks` with `repeatOnLifecycle(Lifecycle.State.STARTED)`.
  - Toggles `WindowManager.LayoutParams.FLAG_SECURE` whenever any task in the displayed list has `isVaultSensitive == true`.
  - Bulk toolbar/bar actions: `btnPauseAll`, `btnResumeAll`, `btnCancelAll` (with glass confirmation dialog), `btnClearHistory`.
  - Per-task conflict dialog (`dialog_background_conflict.xml`): shows item name, source vs. destination size & modified date when available, `Overwrite`, `Skip`, `Rename / Keep Both`, `Apply to all` toggle card/checkbox (visibly highlighted when checked & unfocused on TV), and `Cancel task`.
  - Cancel confirmation dialog (glass `R.style.UFM_Dialog`, `@drawable/bg_dialog_glass`, embedded buttons — never `setPositiveButton`).
  - Full Android TV D-pad focus compliance using `ColorblindPalette`, `TvFocusHelper`, `selector_tv_button_yellow`, `selector_tv_button_danger`, and `tv_button_text_selector`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tasks/BackgroundTasksAdapter.kt`
- **What:** `ListAdapter<BackgroundTaskListItem, RecyclerView.ViewHolder>` with `DiffUtil` and partial payload updates (`PAYLOAD_PROGRESS`) so progress updates do not rebind buttons or steal Android TV D-pad focus.
- **Key details:** Switches between `item_background_task.xml` and `item_background_task_tv.xml` based on `isTv`. Shows context-appropriate actions (`Pause`/`Resume`/`Cancel`/`Resolve Conflict`/`Retry`/`Dismiss`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tasks/ArchiveTaskRunner.kt`
- **What:** Shared runner launching `ArchiveManager.compress`, `extract`, and `addFilesToArchive` on `UfmApplication.applicationScope`, registering with `BackgroundTaskRegistry`, wiring `BackgroundTaskPauseGate`, routing `onConflict` through `BackgroundTaskRegistry.awaitConflictResolution`, and handling partial output cleanup in `finally`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tasks/DeleteTaskRunner.kt`
- **What:** Shared runner executing `DeleteFlowDialogHelper.deleteLocalItemsWithRules` / `deleteNetworkItemsWithRules` on `UfmApplication.applicationScope`, registering with `BackgroundTaskRegistry`, and passing item-boundary pause/cancel hooks.

### Layouts to Create
- `app/src/main/res/layout/activity_background_tasks.xml` — Mobile layout (56dp frosted toolbar, bulk actions strip, grouped `RecyclerView` with fading vertical scrollbars, empty state).
- `app/src/main/res/layout/activity_background_tasks_tv.xml` — TV layout (72dp TV header, `@dimen/tv_safe_horizontal`, D-pad focusable bulk action buttons using `selector_tv_button_yellow`, grouped `RecyclerView`, TV empty state).
- `app/src/main/res/layout/item_background_task.xml` — Mobile glass task card (`mobile_glass_card`, `16dp` radius, operation icon, status badge, progress bar, speed/ETA, per-task action buttons).
- `app/src/main/res/layout/item_background_task_tv.xml` — TV glass task card (`tv_glass_white_10`, `24dp` radius, `selector_tv_button_yellow` / `selector_tv_button_danger` unfocused frosted white-text buttons, high-contrast focus states).
- `app/src/main/res/layout/dialog_background_conflict.xml` — Conflict resolution glass dialog (`@drawable/bg_dialog_glass`, source vs. destination metadata, `Apply to all` checkable card styled for TV unfocused checked state, vertically stacked embedded action buttons).
- `app/src/main/res/layout/dialog_background_cancel_confirm.xml` — Cancel / Cancel All confirmation glass dialog (`@drawable/bg_dialog_glass`, embedded buttons).

### Unit Tests to Create
- `app/src/test/java/za/kilowatch/ultimatefilemanager/tasks/BackgroundTaskModelsTest.kt` — plain JUnit tests for `BackgroundTaskOrdering`, `BackgroundTaskProgressMath`, `BackgroundTaskState` percent clamping, and `BackgroundTaskPauseGate` pause/resume/cancel transitions (including pausing while cancelling).
- `app/src/test/java/za/kilowatch/ultimatefilemanager/tasks/BackgroundTaskRegistryTest.kt` — plain JUnit tests for concurrent registration, independent conflict resolution (two tasks colliding simultaneously), `Apply to all` state, bulk actions (`pauseAll`, `resumeAll`, `cancelAll`, `clearHistory`), and Vault redaction.

---

## Files to Modify

### `app/src/main/AndroidManifest.xml`
- **What:** Register `.tasks.BackgroundTasksActivity` (`exported="false"`), `.tasks.BackgroundTaskService` (`foregroundServiceType="dataSync"`, `exported="false"`), and `.tasks.BackgroundTaskActionReceiver` (`exported="false"`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt`
- **What:** Call `BackgroundTaskRegistry.attachDownloadBridge(this)` in `onCreate()` after `applicationScope` is initialized.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/util/TransferManager.kt`
- **What:** Integrate `SessionImpl` with `BackgroundTaskRegistry`.
- **Key details:**
  - Register each submitted transfer in `BackgroundTaskRegistry` with a `BackgroundTaskPauseGate`.
  - Add `suspend fun checkPausePoint()` to `TransferSession`.
  - Route `SessionImpl.resolveConflict(...)`: show the conflict dialog immediately if the launching browser or `BackgroundTasksActivity` is in the foreground; otherwise call `BackgroundTaskRegistry.awaitConflictResolution(...)` (pausing only that task in `WAITING_CONFLICT` with a notification action) instead of blindly defaulting to `KEEP_BOTH`.
  - Support per-task `pause(handle)` / `resume(handle)` / `cancel(handle)` and map `TransferManager` progress/speed/ETA/completion/failure/cancel to `BackgroundTaskRegistry`.
  - Keep `TransferService` strictly for external player streaming keep-alive (`startStream`/`endStream`) when `BackgroundTaskService` is hosting transfer notifications (avoids duplicate ongoing notifications for the same Copy/Move job).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/LocalPasteEngine.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkPasteEngine.kt`
- **What:** Call `session.checkPausePoint()` between items and pass full source/destination size and modified timestamps into `session.resolveConflict(...)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt`
- **What:**
  - Route `performTransfer` (`TwinWindowActivity.kt:1546`) and `performPasteSlots` (`TabbedBrowserActivity.kt:1596`) through `TransferManager.submit` / `BackgroundTaskRegistry` on `UfmApplication.applicationScope` so Tabbed and Twin Window transfers survive backgrounding and appear in `BackgroundTasksActivity` with pause/resume/cancel/conflict resolution.
  - Route `performDelete` (`TwinWindowActivity.kt:1538`) and `onDeleteRequested`/`onNetworkDeleteRequested` (`TabbedBrowserActivity.kt:2282, 2386`) through `DeleteTaskRunner`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`, `FileBrowserFragment.kt`, `network/NetworkBrowserActivity.kt`, `NetworkBrowserFragment.kt`
- **What:**
  - Wire `performDelete` / `performNetworkDelete` through `DeleteTaskRunner`.
  - Wire `performExtract`, `performCompression`, `executeAddFilesToArchive`, `performNetworkCompression`, `performNetworkExtract` through `ArchiveTaskRunner`, hooking `ArchiveProgressDialog.setOnBackgroundListener` to detach the dialog without cancelling the job.
  - Register Vault encrypt/decrypt flows (`encryptFolderToNewVaultEntry`, `encryptFilesToVault`, `downloadAndEncrypt`) in `BackgroundTaskRegistry` with `isVaultSensitive = true` on `UfmApplication.applicationScope`.
  - Note: Preserve Fragment rules — no concrete Activity casts inside `FileBrowserFragment` / `NetworkBrowserFragment`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/archive/ArchiveManager.kt`
- **What:**
  - Fix cooperative cancellation: replace bare `Thread.currentThread().isInterrupted` checks with `currentCoroutineContext().ensureActive()` (or helper combining both) and rethrow `CancellationException` in `compress` (L398), `extract` (L687), and `addFilesToArchive` (L2180) instead of returning `Result.failure(e)`.
  - Add optional `pauseGate: BackgroundTaskPauseGate? = null` parameter to `compress`, `extract`, and `addFilesToArchive`, calling `pauseGate?.checkPoint()` at safe item boundaries.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/archive/ArchiveProgressDialog.kt`
- **What:** Ensure `btnProgressBackground` reliably calls `onBackgroundListener` and optionally add a subtle link/label indicating the task continues in Background Tasks.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/archive/` & `viewer/` Callers
- `FlatViewActivity.kt`, `SearchActivity.kt`, `RecentFilesActivity.kt`, `DocumentProviderExportHelper.kt`, `ZipViewerActivity.kt`, `SevenZipViewerActivity.kt` — route `compress`/`extract`/`addFilesToArchive` calls through `ArchiveTaskRunner`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/DeleteFlowDialogHelper.kt`
- **What:** Add optional `pauseGate: BackgroundTaskPauseGate? = null` and `onProgress: ((done: Int, total: Int, currentName: String) -> Unit)? = null` parameters to `deleteLocalItemsWithRules` and `deleteNetworkItemsWithRules` so deletes report item-level progress and pause/cancel cleanly at item boundaries.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/VaultCrypto.kt`, `VaultActivity.kt`, `VaultBrowserActivity.kt`
- **What:**
  - Add optional item-level `pauseGate: BackgroundTaskPauseGate? = null` in `VaultActivity.encryptFolder`, `decryptEntry`, and `VaultBrowserActivity.decryptToMirrorAndOpen`, `reEncryptAndFinish`.
  - Move execution onto `UfmApplication.applicationScope`, register with `BackgroundTaskRegistry` using `isVaultSensitive = true`, ensure partial `.enc.tmp` / `mirrorDir` cleanup in `finally` on cancel/error, and never emit plaintext Vault filenames/paths into notifications.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadTransferManager.kt` & `DownloadService.kt`
- **What:**
  - No engine rewrite required. `BackgroundTaskRegistry.attachDownloadBridge()` listens via `TransferUpdateListener` and maps items/actions bi-directionally.
  - Silence `DownloadService`'s duplicate ongoing notification while `BackgroundTaskService` owns the unified summary notification, and route notification taps to `BackgroundTasksActivity`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`, `res/layout/activity_settings.xml`, `res/layout/activity_settings_tv.xml`
- **What:**
  - Create new vector icon `app/src/main/res/drawable/ic_background_tasks.xml` and register it across the UFM icon checklist (`IconCustomizationManager`, `IconCustomizationActivity`, `SettingsActivity`, `ToolbarIconsActivity`, `IconPackExportActivity`, `ToolbarIconsPreferenceManager`, `strings.xml`).
  - Add new section `layoutSectionBackgroundTasks` right after `layoutSectionServersIndexing` (Mobile ~L5414, TV ~L3264, immediately before `layoutSectionSecurity`).
  - Include row `rowBackgroundTasks` following exact Mobile & TV card/row XML conventions so `attachTvSettingsRowFocus`, `applyListSize`, and `filterSettings` work automatically.
  - Register the icon in `SettingsActivity.applySettingsCardIcons()`.
  - Launch `BackgroundTasksActivity` on click; refresh dynamic subtitle (active/paused/conflict count or idle text) in `SettingsActivity.onResume()`.

### `app/src/main/res/values/strings.xml`
- **What:** Add all new string resources for Background Tasks page, empty state, status badges, bulk controls, Settings section header/row/subtitle, conflict resolution dialog, cancel confirmation dialog, and notifications (including redacted Vault notification labels). No existing string keys modified, so no non-English deletions required.

---

## Data Model

```kotlin
enum class BackgroundTaskType {
    COPY, MOVE, DELETE,
    EXTRACT, COMPRESS,
    NETWORK_UPLOAD, NETWORK_DOWNLOAD, NETWORK_COPY, NETWORK_MOVE,
    DOWNLOAD,
    VAULT_ENCRYPT, VAULT_DECRYPT
}

enum class BackgroundTaskStatus {
    RUNNING, PAUSING, PAUSED, WAITING_CONFLICT, COMPLETED, FAILED, CANCELLED
}

enum class TaskConflictAction {
    OVERWRITE, SKIP, KEEP_BOTH, CANCEL
}

data class BackgroundConflictInfo(
    val itemName: String,
    val isFolder: Boolean,
    val sourceSizeBytes: Long?,
    val destSizeBytes: Long?,
    val sourceModifiedMs: Long?,
    val destModifiedMs: Long?,
    val showApplyToAll: Boolean = true
)

data class BackgroundConflictDecision(
    val action: TaskConflictAction,
    val applyToAll: Boolean
)

data class BackgroundTaskState(
    val id: String,
    val type: BackgroundTaskType,
    val title: String,
    val subtitle: String = "",
    val destinationLabel: String = "",
    val status: BackgroundTaskStatus = BackgroundTaskStatus.RUNNING,
    val isVaultSensitive: Boolean = false,
    val currentItemName: String = "",
    val itemsProcessed: Int = 0,
    val totalItems: Int = 0,
    val bytesProcessed: Long = 0L,
    val totalBytes: Long = 0L,
    val indeterminate: Boolean = false,
    val speedBytesPerSec: Long = 0L,
    val etaMs: Long = 0L,
    val errorMessage: String? = null,
    val conflictInfo: BackgroundConflictInfo? = null,
    val supportsPause: Boolean = true,
    val supportsResume: Boolean = true,
    val supportsRetry: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val completedAtMs: Long? = null
)
```

---

## Dependencies
- **None added.** Reuses existing Kotlin coroutines, AndroidX lifecycle/RecyclerView/DiffUtil, Material Components, and existing UFM foreground service/notification infrastructure.

---

## Test Plan
- **Unit Tests (plain JUnit):**
  - `BackgroundTaskModelsTest`: state grouping/ordering (`WAITING_CONFLICT` → `RUNNING`/`PAUSING` → `PAUSED` → History), monotonic progress/ETA clamping, indeterminate fallback when total ≤ 0, and `BackgroundTaskPauseGate` pause/resume/cancel edge cases (pause while cancelling, cancel while paused).
  - `BackgroundTaskRegistryTest`: concurrent tasks, independent conflict resolution across 2 simultaneous conflicts, `Apply to all`, bulk actions (`pauseAll`, `resumeAll`, `cancelAll`, `clearHistory`), and Vault redaction guarantees.
- **Build Verification:**
  - Verify compilation of Google mobile debug (`assembleGoogleMobileDebug`), plus TV/FOSS compatibility checks as needed.
- **Manual Verification Checklist (mapped to spec FRs):**
  - **FR-01 / FR-02:** Start Copy, Move, Delete, Extract, Compress, Network transfer, HTTP download, and Vault encrypt/decrypt from Standalone, Tabbed, and Twin Window browsers; confirm all appear in `BackgroundTasksActivity`.
  - **FR-03 / FR-04:** Tap ongoing/paused/conflict notification → lands on `BackgroundTasksActivity`; open Settings → new **Background Tasks** section → opens `BackgroundTasksActivity` with accurate count subtitle.
  - **FR-08 – FR-12:** Run 2+ tasks simultaneously; pause/resume/cancel individually; test Pause All / Resume All / Cancel All / Clear History; verify safe `Pausing...` transition on item-boundary operations.
  - **FR-13 – FR-15:** Trigger duplicate file conflict while another task runs; verify only affected task enters `WAITING_CONFLICT`; test Overwrite, Skip, Rename (Keep Both), Apply to all, and Cancel.
  - **FR-16 – FR-19:** Verify persistent notification actions work while app is backgrounded; deny `POST_NOTIFICATIONS` on Android 13+ and confirm tasks still run and remain controllable via Settings → Background Tasks.
  - **FR-20 – FR-21:** Verify completed/failed/cancelled remain visible in session with working Retry (failed) and Clear History.
  - **FR-22 – FR-24:** Test on Android TV with D-pad across default and Colorblind palettes: Focused (yellow + dark text + marker), Selected/Checked unfocused (`Apply to all` accent tint + 2dp border + white text), and Unfocused buttons (frosted glass + bright white text/icons).

---

## Risks & Mitigations
- **Duplicate notifications from `TransferService` + `DownloadService` + `BackgroundTaskService`:**
  - *Mitigation:* Route `TransferManager` transfer notifications exclusively through `BackgroundTaskService` (leaving `TransferService` for external streaming keep-alive). For downloads, ensure `BackgroundTaskService` displays a single unified summary rather than conflicting with `DownloadService`, or update `DownloadService` notification tap intent to open `BackgroundTasksActivity` while keeping foreground keep-alive clean.
- **Vault sensitive path/name leakage in notifications or screenshots:**
  - *Mitigation:* Flag all Vault tasks `isVaultSensitive = true`. Redact all filenames/paths with generic copy (e.g., `"Encrypted Vault"`) in system notifications always **and** inside `BackgroundTasksActivity` unless the Vault is unlocked. `BackgroundTasksActivity` also enables `FLAG_SECURE` whenever any Vault task is present.
- **Android 12+ `ForegroundServiceStartNotAllowedException` & Android 15 `dataSync` 6-hour timeout:**
  - *Mitigation:* Mirror the proven `ProcessLifecycleOwner` foreground check from `TransferService`/`DownloadTransferManager`, use `BroadcastReceiver` (`BackgroundTaskActionReceiver`) for notification actions, and implement `onTimeout()` cleanly with safe pause/cancel.
- **Mid-task blocking I/O during Pause/Cancel:**
  - *Mitigation:* For item-boundary operations (Delete, Compress, Extract, Vault), enter `PAUSING` immediately and check `BackgroundTaskPauseGate.checkPoint()` between entries; for active network transfers, close registered sockets on Cancel (existing `closeActiveIo()` pattern in `TransferManager`).
- **TV D-pad focus loss on frequent progress updates:**
  - *Mitigation:* Throttle `StateFlow` progress emissions to ~66ms and use `DiffUtil` with `PAYLOAD_PROGRESS` so only text/progress bar views update while focused action buttons are never rebound or recreated.
- **`ArchiveManager` swallowing `CancellationException`:**
  - *Mitigation:* Explicitly rethrow `CancellationException` before `catch (e: Exception)` in `compress`, `extract`, and `addFilesToArchive`, and check `currentCoroutineContext().ensureActive()` in inner loops.
- **Missing `BackgroundTaskRegistry` cleanup on process restart:**
  - *Mitigation:* Registry is purely in-memory for session history (matches spec Out of Scope), so process restart always begins with a clean state and zero phantom "Running" tasks.
