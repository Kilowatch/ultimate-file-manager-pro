# Implementation Plan: SMB Sort & Filter Enforcement and Advanced Sync New-File Triggering

## Goals
Satisfy all Functional Requirements (`FR-01`–`FR-14`), Non-Functional Requirements (`NFR-01`–`NFR-04`), and Success Criteria in [spec.md](file:///F:/Share/UFM/.plans/spec.md), incorporating all confirmed decisions from [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
1. **SMB Sort & Filters:** Consistently load, apply, persist, and clear global and per-folder `SortFilterState` (sort mode, sort order, file-type filter, date filter, size filter, tags, show-hidden, group-by-date, view mode, show-extensions, and recursive subfolder inheritance) on SMB servers in both Server mode and Share mode across Standalone, Tabbed, and Twin Window browsers on Mobile and Android TV.
2. **Advanced Sync New-File Triggering:** Reliably detect and synchronize brand-new and modified/overwritten files across root and nested subfolders (including newly created subfolders) in instant/real-time mode (foreground, background, app-closed, and post-reboot) and scheduled/interval mode, across `upload`, `download`, `twoway`, and local-to-local profiles.

---

## Architecture Overview

### Part 1: SMB Sort & Filter Pipeline
Root-cause analysis uncovered four systemic defects:
1. **Stale path & coroutine race (`NetworkBrowserActivity.kt:3611–3634`):** `loadDirectory(targetPath)` loaded per-folder sort settings using `currentPath` (the *previous* folder) in a separate uncancelled coroutine racing against `loadJob`. Moving sort/filter loading *inside* `loadJob` using `targetPath` and committing it atomically with `navGuard.commitSuccess(...)` before `applyData()` eliminates both bugs.
2. **Directory/Share wipeout on `dateFilter` (`NetworkBrowserActivity.kt:3929`, `NetworkBrowserFragment.kt:2999`):** SMB Server-mode root shares have `lastModified = 0L`, and `matchesDate()` rejects `lastModified <= 0L`. Exempting `isDirectory` from `matchesDate` (matching `matchesCategory`, `matchesSize`, and `activeTags`) protects both SMB shares and directories.
3. **Key resolution & inheritance ambiguity (`SortFilterPreferenceManager.kt`):**
   - Path normalization will normalize backslashes and repeated slashes (`\\` → `/`, `/+` → `/`).
   - Recursive parent walk will check both canonical and legacy leading-slash parent keys; the unsafe pre-parent-walk `substringAfter('/')` fallback will be fixed so a non-recursive root share `"Movies"` cannot hijack `"ShareA/Movies"`.
   - Separating `hasExactFolderOverride(...)` from `hasFolderOverride(...)` (exact or inherited) prevents view-mode toggles from cloning parent recursive rules onto child folders and allows `Scope.GLOBAL` clearing to remove exact + legacy keys cleanly.
4. **UI Container Parity:**
   - **Standalone (`NetworkBrowserActivity`):** Fix `presentDisplayFiles()` (`effectiveShowHidden()`), per-folder `groupByDate` load/save, `onResume()` reload, `onToggleHidden()` with folder overrides, and `performSearch()` `isTvRoot`.
   - **Tabbed & Twin Window (`NetworkBrowserFragment` + `TabbedBrowserActivity`):** Keep `R.id.btnSort` accessible in Twin Window (`isTwinWindow == true`, matching `FileBrowserFragment`), propagate active folder override badge state to `TabbedBrowserActivity`, and apply the same `groupByDate`, `onResume()`, and clear-override fixes with zero Activity casts.

### Part 2: Advanced Sync Reliable New-File Detection & Subfolder Sync
Root-cause analysis uncovered five systemic defects:
1. **Non-recursive `FileObserver` & missing `CLOSE_WRITE` (`InstantSyncWatcher.kt`):** Upgrade from one `FileObserver` per profile to a per-profile recursive directory watch map (bounded by a 256-directory safety cap to respect Android's `inotify` limits), adding `FileObserver.CLOSE_WRITE`, `DELETE_SELF`, and `MOVE_SELF`. Dynamically attach child observers when new subdirectories are created/moved in, detach on delete/move-out, and watch the correct local root(s) by direction (`upload` → `localUri`, local `download` → `destLocalUri`, local `twoway` → both, remote `download` → none).
2. **Dropped triggers on constraints (`InstantSyncWatcher.kt:351–360`):** Remove early `return` drops for low battery and non-Wi-Fi; instead attach WorkManager `Constraints` (`setRequiresBatteryNotLow(true)` + `UNMETERED`/`CONNECTED`/`NOT_REQUIRED` as appropriate) so triggers defer cleanly until constraints are met. Check both `instant_sync_<id>` and `advanced_sync_<id>` work states to prevent concurrent execution of the same profile.
3. **Background / App-Closed Survival (Q3):** Introduce a lightweight `InstantSyncForegroundService` (`foregroundServiceType="dataSync"`, silent `IMPORTANCE_MIN` notification channel, `START_STICKY`) started only when ≥1 enabled instant-sync profile exists and stopped automatically when none remain, backed by a WorkManager `ContentUriTrigger` + periodic catch-up fallback (`InstantSyncFallbackWorker`) in case an OEM battery killer terminates the service, plus restoration from `BootReceiver`.
4. **Subfolder Sync & Modified-File Detection (`AdvancedSyncWorker.kt`):** Generalize `profile.downloadSubfolders` ("Include subfolders") across all 6 sync methods (`doUpload`, `doDownload`, `doTwoway`, `doLocalUpload`, `doLocalDownload`, `doLocalTwoway`). Index files by normalized `relativePath` (fixing the `doDownload` flat-name comparison bug and `syncedFileHashes` collisions), create missing remote/local parent directories, fix `doLocalDownload` overwriting `profile.direction`, honor `conflictStrategy` and modified-file mtime/size checks in `twoway`, guard `lastMod > 0L` in `passesSizeAgeFilters`, and ensure `InstantSyncWatcher.onSyncCompleted` runs in a `finally` block for *both* local and remote sync paths.
5. **UI & Localization (`AdvancedSyncEditActivity` + Mobile/TV XML + `strings.xml`):** Make `layoutDownloadSubfolders` visible for all sync directions, default to ON (`true`) for new profiles, update the English label/summary strings to "Include subfolders", clean stale keys from all 18 non-English `values-*/strings.xml`, and run `python -u translate_strings.py verify`.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/sync/advanced/InstantSyncForegroundService.kt` — Persistent Instant Sync Monitor Service
- **What:** Lightweight foreground `Service` that keeps `InstantSyncWatcher` `FileObserver` trees alive when UFM is backgrounded or closed, as long as at least one enabled instant-sync profile exists (for `upload`, `twoway`, or local-to-local profiles).
- **Key details:**
  - `foregroundServiceType="dataSync"`, `START_STICKY`.
  - Notification channel: `CHANNEL_ID = "instant_sync_monitor_channel"`, `IMPORTANCE_MIN` (silent, no badge), `NOTIFICATION_ID = 2999`. Tap opens `AdvancedSyncActivity`.
  - Companion helper `syncServiceState(context: Context)`: inspects `AdvancedSyncProfileRepository` on a background thread; starts service (wrapping `startForegroundService` in `try/catch` for Android 12+ `ForegroundServiceStartNotAllowedException`) if ≥1 watchable instant-sync profile is enabled, or calls `stopService` if 0 exist.
  - `onStartCommand`: calls `startForeground(...)` immediately, then invokes `InstantSyncWatcher.rewatchAll(applicationContext)` on a background thread.
  - `onDestroy`: releases watchers only if no watchable instant-sync profiles remain enabled.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/sync/advanced/InstantSyncFallbackWorker.kt` — WorkManager ContentUriTrigger & Catch-Up Worker
- **What:** `CoroutineWorker` scheduled by `AdvancedSyncScheduler` whenever ≥1 watchable instant-sync profile is enabled, acting as an OEM-resilient safety net if `InstantSyncForegroundService` is killed.
- **Key details:**
  - Triggered via WorkManager `Constraints.Builder().addContentUriTrigger(MediaStore.Files.getContentUri("external"), true)` (API 24+) and a 15-minute periodic catch-up work request (`"instant_sync_fallback_periodic"`).
  - On execution: re-ensures `InstantSyncForegroundService.syncServiceState(applicationContext)` (best-effort) and dispatches `InstantSyncWatcher.triggerCatchUpForEnabledProfiles(applicationContext)` (which enqueues constrained `AdvancedSyncWorker` runs for watchable instant-sync profiles if not already running) and re-arms the `ContentUriTrigger` one-shot request.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/SmbSortFilterNormalizationTest.kt` — Unit Tests for SMB Path Key & Override Logic
- **What:** Pure JUnit tests (no `android.util.Log` calls in tested helpers) verifying SMB path normalization (`\`, `//`, leading/trailing `/`, empty root), `formatNetworkDisplayPath`, parent-walk ordering, and non-collision between `"ShareA/Movies"` and root share `"Movies"`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/sync/advanced/AdvancedSyncDecisionTest.kt` — Unit Tests for Sync Change Detection & Relative Path Helpers
- **What:** Pure JUnit tests verifying relative path normalization, `needsSync` decision logic (new files, modified size, newer mtime, equal files), `twoway` conflict strategy resolution (`skip`, `newest`, `keep_local`, `keep_remote`), `lastMod == 0L` age filter guard, and watchable direction selection.

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/SortFilterPreferenceManager.kt` — SMB Path Normalization, Exact vs Inherited Overrides & Clean Clearing
- **What:** Fix key normalization, parent-walk lookup, and legacy key cleanup for network/SMB paths.
- **Key details:**
  - Extract pure helper `normalizeNetworkPath(remotePath: String): String` (replaces `\` with `/`, collapses `/+` to `/`, trims whitespace and leading/trailing `/`) and `formatNetworkDisplayPath(shareName: String, remotePath: String): String` (returns `"$shareName/"` for root, `"$shareName/$clean"` otherwise).
  - Update `folderKey(shareId, remotePath)` (L323–326) to use `normalizeNetworkPath`.
  - Fix `loadForNetworkPath` (L576–630):
    1. Exact match `folderKey(shareId, cleanPath)` and legacy unnormalized variants (`legacyFolderKey(shareId, remotePath)`, `"/$cleanPath"`).
    2. Recursive parent walk (`"a/b/c"` → `"a/b"` → `"a"`): check canonical `folderKey(shareId, parent)` AND legacy `legacyFolderKey(shareId, "/$parent")` for `isRecursive == true`.
    3. Recursive root check: `folderKey(shareId, "")` AND `legacyFolderKey(shareId, "/")` for `isRecursive == true`.
    4. Remove the unsafe pre-parent-walk `cleanPath.substringAfter('/')` lookup that allowed root share `"Movies"` to hijack `"ShareA/Movies"`.
  - Add `hasExactFolderOverride(context: Context, path: String, shareId: String? = null): Boolean` to distinguish an override stored directly on `path` from an inherited recursive parent override.
  - Add `clearFolderSpecificForPath(context: Context, path: String, shareId: String? = null)` that clears both canonical and legacy key variants (`remotePath`, `clean`, `"/$clean"`, `"$clean/"`, `"/$clean/"`) so legacy overrides cannot ghost back.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` — Standalone SMB Sort & Filter Fixes
- **What:** Fix stale-path loading, coroutine race, `dateFilter` wiping out SMB shares, per-folder `groupByDate`, `showHidden` in `presentDisplayFiles`, `onResume()` refresh, view-mode cloning, `onToggleHidden`, and `performSearch` `isTvRoot`.
- **Key details:**
  - Add `private var folderSpecificGroupByDate: Boolean? = null` and `private fun effectiveGroupByDate(): Boolean = folderSpecificGroupByDate ?: DateGroupPreferenceManager.isEnabled(this)`.
  - In `loadDirectory(targetPath, forceReload)` (L3610–3741): remove the separate `lifecycleScope.launch` (L3611–3634). Instead, load `state`, `hasFolderOverride`, and `viewModeToApply` using **`targetPath`** inside `loadJob` on `Dispatchers.IO`, and apply all sort/filter/groupByDate/viewMode/badge state on `Dispatchers.Main` right after `navGuard.commitSuccess(navToken, targetPath)` and before `applyData()`.
  - In `computeDisplayFiles()` (L3923–3933): exempt `it.isDirectory` from `dateFilter` (`if (dateFilterNow != DateFilter.ANY) { list = list.filter { it.isDirectory || SortFilterSheet.matchesDate(it.lastModified, dateFilterNow) } }`), matching `filterType`, `sizeFilter`, and `activeTags`.
  - In `presentDisplayFiles()` (L4092): pass `showHidden = effectiveShowHidden()` instead of `HiddenFilesManager.isShowHiddenFilesEnabled`.
  - In `showSortFilterSheet()` (L4215–4315):
    - Pass `sheet.currentGroupByDate = effectiveGroupByDate()`.
    - Use `formatNetworkDisplayPath(...)` for `folderDisplayPath`.
    - When `scope == Scope.FOLDER`: set `folderSpecificGroupByDate = groupByDate`, update `fileAdapter.isGroupedByDate = groupByDate`, and do **not** overwrite global `DateGroupPreferenceManager`.
    - When `scope == Scope.GLOBAL`: call `SortFilterPreferenceManager.clearFolderSpecificForPath(ctx, currentPath, share.id)`, reset `folderSpecificGroupByDate = null`, and update global `DateGroupPreferenceManager`.
  - In view-mode toggles (L1192–1208, L1760–1777): check `hasExactFolderOverride` on `Dispatchers.IO` instead of `hasFolderOverride` on main thread.
  - In `onResume()` (L847–858): reload sort/filter state for `currentPath` on `Dispatchers.IO` and re-apply `applyData()` + `updateSortBadge()` if anything changed (e.g., after returning from `FolderSortManagerActivity`).
  - In `onToggleHidden()` (L1419–1423): if `folderSpecificShowHidden != null`, toggle `folderSpecificShowHidden` and persist to the folder override; otherwise toggle global `HiddenFilesManager`.
  - In `performSearch()` (L1893): fix `isTvRoot = share.type == ShareType.TV && currentPath.isEmpty() && !isTv`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt` — Tabbed & Twin Window SMB Sort & Filter Fixes
- **What:** Apply the same SMB sort/filter fixes as `NetworkBrowserActivity` and restore Sort & Filter access in Twin Window mode.
- **Key details:**
  - Keep `R.id.btnSort` visible in Twin Window mode (L922–923: remove `btnSort?.visibility = View.GONE`, matching `FileBrowserFragment.kt:1080–1087`).
  - Add `var hasActiveFolderSortOverride: Boolean = false` and optional callback `var onSortBadgeChanged: ((Boolean) -> Unit)? = null` so `TabbedBrowserActivity` can update its toolbar sort badge without Activity casts.
  - Add `folderSpecificGroupByDate` + `effectiveGroupByDate()`, apply `fileAdapter.isGroupedByDate` in `loadDirectory()` (L1085–1100), and stop leaking `Scope.FOLDER` `groupByDate` to global `DateGroupPreferenceManager` in `showSortFilterSheet()` (L3100, L3175–3178).
  - In `sortAndFilterFiles()` (L2999): exempt `it.isDirectory` from `matchesDate`.
  - In `showSortFilterSheet()` (L3105–3166): use `formatNetworkDisplayPath(...)` and `clearFolderSpecificForPath(...)`.
  - In view-mode toggles (L788–797, L2643–2652, L2700–2709): use `hasExactFolderOverride` on `Dispatchers.IO`.
  - In `onResume()` (L401–414): reload sort/filter state for `currentPath` on `Dispatchers.IO` and refresh list + badge if changed.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt` — Tabbed Sort Badge Synchronization
- **What:** Reflect active SMB/network per-folder sort overrides on the shared toolbar `btnSort` icon.
- **Key details:**
  - Wire `NetworkBrowserFragment.onSortBadgeChanged` and update `btnSort` tint on tab switch (`updateSortBadgeForActiveTab()`) using the same accent tint pattern as `NetworkBrowserActivity.updateSortBadge()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FolderSortManagerAdapter.kt` — Summary Accuracy
- **What:** Fix `FilterType.OTHER` mislabeled as `"All"` (L75–84) and append concise indicators when `isRecursive`, `dateFilter != ANY`, or `sizeFilter != ANY` is active.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/sync/advanced/InstantSyncWatcher.kt` — Recursive Watching, `CLOSE_WRITE`, Direction Awareness & Deferred Constraints
- **What:** Replace single-directory `FileObserver` with recursive per-profile watch trees, fix event mask, handle directions properly, defer on constraints via WorkManager, and prevent concurrent worker races.
- **Key details:**
  - Replace `watchers: MutableMap<String, FileObserver>` with `watchers: MutableMap<String, MutableMap<String, FileObserver>>` (profileId → normalizedDirPath → FileObserver) and `watchPaths: MutableMap<String, MutableSet<String>>`, preserving `stopWatchingVolume(volumePath)` and `activeWatchesUnder(volumePath)` contracts for safe USB/SD eject!
  - Add `MAX_SUBDIRS_PER_PROFILE = 256` cap when attaching recursive observers.
  - Determine watchable root directories via pure helper `getWatchedRootPaths(profile: AdvancedSyncProfile): List<String>`:
    - Remote `download` (`destLocalUri.isEmpty() && direction == "download"`): empty list (no local watching).
    - Remote `upload` / `twoway`: `[localUri]`.
    - Local-to-local (`destLocalUri.isNotEmpty()`): `"upload"` → `[localUri]`, `"download"` → `[destLocalUri]`, `"twoway"` → `[localUri, destLocalUri]`.
  - Add `hasWatchableInstantProfiles(context: Context): Boolean` helper used by `InstantSyncForegroundService` and `AdvancedSyncScheduler`.
  - Expand `FileObserver` mask to `CREATE or CLOSE_WRITE or MODIFY or DELETE or MOVED_FROM or MOVED_TO or DELETE_SELF or MOVE_SELF`.
  - In `onEvent(event, path)`:
    - Ignore events for profiles currently executing a sync (`activeSyncProfiles`) if the event is caused by the worker writing downloaded files? **Correction:** Do NOT blindly ignore events during sync (external new files arriving mid-sync must set `pendingTriggers`); instead, `AdvancedSyncWorker` marks `isDownloadingToLocal` only for remote `download` (which isn't watched anyway) or records written file paths briefly (`recentlyWrittenByWorker` with 3s TTL) so `twoway` downloads don't self-trigger a redundant follow-up loop while genuine external files DO trigger `pendingTriggers`!
    - On `CREATE` or `MOVED_TO` of a directory (when `profile.downloadSubfolders` is true): dynamically attach recursive child `FileObserver`(s) to the new directory tree and fire `onFileEvent`.
    - On `DELETE`/`MOVED_FROM`/`DELETE_SELF`/`MOVE_SELF`: detach observers under the removed directory.
  - In `performTrigger(context, profile)`:
    - Remove early `if (!isBatteryOk) return` and `if (profile.wifiOnly && !isOnWifi) return` drops.
    - Query BOTH `"instant_sync_${profile.id}"` AND `"advanced_sync_${profile.id}"` work infos; if either is `RUNNING` or `ENQUEUED`, add `profile.id` to `pendingTriggers` and return.
    - Build `OneTimeWorkRequest` with `Constraints`:
      - `setRequiresBatteryNotLow(true)`
      - If remote (`profile.destLocalUri.isEmpty()`): `setRequiredNetworkType(if (profile.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)`
      - If local-to-local: `NetworkType.NOT_REQUIRED`
    - Add tags `"advanced_sync"` and `"instant_sync_${profile.id}"`.
  - Add `triggerCatchUpForEnabledProfiles(context: Context)` for `InstantSyncFallbackWorker`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/sync/advanced/AdvancedSyncScheduler.kt` — Constraints, Fallback Scheduling & Clean Cancellation
- **What:** Fix local-to-local network constraint, cancel instant work on `cancelSync`, and manage `InstantSyncFallbackWorker` lifecycle.
- **Key details:**
  - In `scheduleSync` (L18–22): use `NetworkType.NOT_REQUIRED` when `profile.destLocalUri.isNotEmpty()`; otherwise `UNMETERED`/`CONNECTED`.
  - In `scheduleSync` (L52): clamp periodic interval with `.coerceAtLeast(15)` (matching WorkManager's `MIN_PERIODIC_INTERVAL_MILLIS`).
  - In `cancelSync(context, profileId)` (L103–106): also cancel `"instant_sync_$profileId"`.
  - Add `syncInstantFallback(context: Context)`: if `InstantSyncWatcher.hasWatchableInstantProfiles(context)` is true, enqueue `InstantSyncFallbackWorker` (both `ContentUriTrigger` one-shot on API 24+ and 15-min periodic unique work); otherwise cancel both fallback work names.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/sync/advanced/AdvancedSyncWorker.kt` — Recursive Subfolders, Modified-File Sync, Conflict Respect & Guaranteed `onSyncCompleted`
- **What:** Enable recursive subfolder syncing across all 6 sync methods, fix `doDownload` relative-path comparison, fix `doLocalDownload` direction corruption, fix `twoway` conflict & same-size newer-mtime handling, fix `syncedFileHashes`, fix `passesSizeAgeFilters` `lastMod == 0L` guard, and guarantee `onSyncCompleted` on all exit paths.
- **Key details:**
  - Wrap BOTH the local-to-local branch (L71–128) and the network branch (L130–232) inside a single `try / finally` that calls `InstantSyncWatcher.onSyncCompleted(applicationContext, profile.id)` whenever `profile.instantSyncEnabled` is true.
  - Add `listLocalFilesRecursive(rootDir: File, includeSubfolders: Boolean): List<Pair<File, String>>` returning `(file, relativePath)` using `/` separators (honoring `SyncStorageHelper.listFiles`).
  - Add `ensureRemoteParentDirs(share: NetworkShare, baseRemotePath: String, relativePath: String)` using existing `mkdirByType` (caching already-created relative dir paths per sync run).
  - Add `ensureLocalParentDirs(rootDir: File, relativePath: String)` (handles `DIRECT` `mkdirs()` and SAF/DocumentFile subdirectory creation via `SyncStorageHelper`).
  - **`doUpload`:** When `profile.downloadSubfolders` is true, use `listLocalFilesRecursive` + `listRemoteFilesRecursive`, compare by normalized `relativePath`, create remote parent dirs before uploading, and hash `relativePath` in `syncedFileHashes` (with backward-compat match for bare `name` on root files).
  - **`doDownload`:** Fix L351 to resolve `localFile` using `relativePath` (not `remoteFile.name`), ensure local parent dirs on download, and walk local subfolders for deletion sync when `profile.downloadSubfolders` is true.
  - **`doTwoway`:** Support recursive listing on both sides when `profile.downloadSubfolders` is true; apply `passesFilters` + `passesSizeAgeFilters` to remote files; record worker-written local paths in `InstantSyncWatcher.markWrittenByWorker(path)` to prevent self-trigger loops; evaluate `needsUpload` / `needsDownload` / `conflicts` cleanly so `profile.conflictStrategy` (`skip`, `newest`, `keep_local`, `keep_remote`) is respected whenever both sides exist and differ (size or mtime > 2s tolerance), and save `profile` via `repo.save(profile)` at completion.
  - **`doLocalUpload` / `doLocalDownload` / `doLocalTwoway`:**
    - Support recursive `relativePath` listing + destination parent dir creation when `profile.downloadSubfolders` is true.
    - Fix `doLocalDownload` (L589–597): pass an internal `persistProfile = false` or helper so it never overwrites the persisted profile's `direction` from `"download"` to `"upload"`.
    - Update `profile.lastSyncTime` and `profile.lastSyncFileCount` **before** calling `repo.save(profile)`.
    - Apply the same `twoway` conflict/mtime fix and `repo.save(profile)` in `doLocalTwoway`.
  - **`passesSizeAgeFilters(file: File, profile)` (L1258–1274):** Guard `minAgeMinutes` and `maxAgeMinutes` checks with `if (lastMod > 0L)` (matching the `NetworkFile` overload).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/sync/advanced/AdvancedSyncEditActivity.kt` & `AdvancedSyncActivity.kt` — Generalized Subfolders Toggle & Service Sync
- **What:** Show the subfolders switch for all sync directions, default to ON for new profiles, and keep `InstantSyncForegroundService` + `AdvancedSyncScheduler.syncInstantFallback` synchronized on save/toggle/delete.
- **Key details:**
  - In `AdvancedSyncEditActivity.kt`:
    - Remove the `if (selectedDirection == "download") View.VISIBLE else View.GONE` hiding in `updateDirectionSections()` (L478–479) — keep `layoutDownloadSubfolders` visible for all directions.
    - In `onCreate()` for new profiles (`profileId == null`), set `switchDownloadSubfolders?.isChecked = true`.
    - In `doSaveProfile()`: after saving and calling `InstantSyncWatcher` / `AdvancedSyncScheduler`, call `InstantSyncForegroundService.syncServiceState(applicationContext)` and `AdvancedSyncScheduler.syncInstantFallback(applicationContext)`.
  - In `AdvancedSyncActivity.kt`:
    - When toggling profile enabled/disabled or deleting a profile, call `InstantSyncForegroundService.syncServiceState(applicationContext)` and `AdvancedSyncScheduler.syncInstantFallback(applicationContext)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/receiver/BootReceiver.kt` — Startup & Reboot Restoration
- **What:** Start `InstantSyncForegroundService` and arm WorkManager fallback on app launch and device reboot when enabled instant-sync profiles exist.
- **Key details:**
  - `UfmApplication.kt` (L665): call `InstantSyncForegroundService.syncServiceState(this@UfmApplication)` and `AdvancedSyncScheduler.syncInstantFallback(this@UfmApplication)` alongside `InstantSyncWatcher.rewatchAll(this@UfmApplication)`.
  - `BootReceiver.kt` (L35): call `InstantSyncForegroundService.syncServiceState(context.applicationContext)` and `AdvancedSyncScheduler.syncInstantFallback(context.applicationContext)` (plus re-verify `AdvancedSyncScheduler.scheduleSync` for enabled scheduled/interval profiles).

### `app/src/main/AndroidManifest.xml` — Service Registration
- **What:** Register `InstantSyncForegroundService` with `android:foregroundServiceType="dataSync"` and `android:exported="false"`. (Permissions `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, and `RECEIVE_BOOT_COMPLETED` are already declared.)

### `app/src/main/res/layout/activity_advanced_sync_edit.xml` & `activity_advanced_sync_edit_tv.xml` — Subfolders Toggle Visibility & Default
- **What:** Change `layoutDownloadSubfolders` from `android:visibility="gone"` to `android:visibility="visible"` and set `android:checked="true"` on `switchDownloadSubfolders` in both Mobile (L632–655) and TV (L304–327) layouts, preserving all existing TV D-pad focus and readability attributes.

### `app/src/main/res/values/strings.xml` (+ Non-English Cleanup)
- **What:**
  - Update `download_subfolders` → `"Include subfolders"` and `download_subfolders_summary` → `"Recursively sync files inside all subfolders"`.
  - Per the **String Updates & Translation Cleanup Rule**, delete `download_subfolders` and `download_subfolders_summary` from all 18 non-English `app/src/main/res/values-*/strings.xml` files.
  - Add new strings: `instant_sync_channel_name`, `instant_sync_monitoring_title`, `instant_sync_monitoring_text`.
  - *(Verified: none of these strings are overridden in `app/src/foss/res/` or `app/src/tv/res/`.)*
  - Run `python -u translate_strings.py verify` as the final implementation task.

---

## Data Model
- **`AdvancedSyncProfile` (`advanced_sync_profiles.json`):** No breaking schema change. Reuses existing boolean field `downloadSubfolders` (JSON key `"downloadSubfolders"`). Existing saved profiles deserialize cleanly without migration; new profiles created in `AdvancedSyncEditActivity` default to `true`.
- **`SortFilterPreferenceManager` (`ufm_folder_sort_prefs`):** No breaking schema change. Canonical network keys remain `"net_" + sha256("$shareId:$clean").take(40)`. Legacy unnormalized keys remain readable and are now cleanly removed on `clearFolderSpecificForPath`. No new `SharedPreferences` files are added (so `SettingsBackupManager.kt` already backs up both `ufm_folder_sort_prefs` and `advanced_sync_profiles.json`).

---

## Dependencies
- No new third-party dependencies required. Uses existing AndroidX WorkManager (`androidx.work`), Android `FileObserver`, `ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC`, and existing `EncryptedSharedPreferences`.

---

## Test Plan
1. **Automated Unit Tests (`./gradlew testMobileGoogleDebugUnitTest`):**
   - `SmbSortFilterNormalizationTest`: verifies SMB path normalization (`\`, `//`, leading/trailing `/`, root `""`), `formatNetworkDisplayPath`, recursive parent inheritance, and non-collision between `"ShareA/Movies"` and root `"Movies"`.
   - `AdvancedSyncDecisionTest`: verifies `getWatchedRootPaths` across all directions and local/remote modes, relative path normalization, `needsSync` for new/modified-size/newer-mtime files, `twoway` conflict resolution strategies, and `lastMod == 0L` filter guard.
2. **Build Verification:**
   - `./gradlew assembleMobileGoogleDebug assembleTvGoogleDebug` (and verify FOSS flavour compiles cleanly).
3. **Manual / On-Device Verification (in `/test`):**
   - **FR-01–FR-07:** Test SMB Server mode (root shares + drilling into shares/subfolders) and SMB Share mode across Standalone, Tabbed, and Twin Window on Mobile & Android TV: apply custom sort, date/size/type filters, `groupByDate`, `showHidden`, recursive override, view mode toggle, and clearing back to Global.
   - **FR-08–FR-14:** Create an Advanced Sync profile with Instant Sync + Include Subfolders: add new files & modified files in root and newly created nested subfolders while app is in foreground, backgrounded, and swiped closed; verify offline/Wi-Fi-only deferral and post-reboot restoration; verify scheduled/interval runs pick up new files.

---

## Risks & Mitigations
- **Android 12+ `ForegroundServiceStartNotAllowedException` when starting FGS from background/boot:** Wrap `ContextCompat.startForegroundService` in `try/catch` and fall back gracefully to in-process `InstantSyncWatcher` + `InstantSyncFallbackWorker` (WorkManager) without crashing.
- **Android `inotify` watch limit on deeply nested watched trees:** Cap recursive `FileObserver` attachments at `MAX_SUBDIRS_PER_PROFILE = 256` per profile, log a warning if reached, and rely on `InstantSyncFallbackWorker` / scheduled runs for deeper levels.
- **Self-trigger infinite loop in `twoway` instant sync:** Track paths recently written by `AdvancedSyncWorker` in a short-lived TTL set (`recentlyWrittenByWorker`, 3 seconds) so worker-downloaded files do not re-trigger `InstantSyncWatcher`, while external user files arriving mid-sync still queue `pendingTriggers`.
- **USB/SD volume unmount blocked by recursive `FileObserver` inodes:** Record all watched directory paths in `watchPaths` per profile so `stopWatchingVolume(volumePath)` cleanly stops every child `FileObserver` under an ejected volume.
- **Backward compatibility for existing `downloadSubfolders` profiles:** Keep the JSON key `"downloadSubfolders"` unchanged so existing backups and saved profiles load cleanly without data loss.
