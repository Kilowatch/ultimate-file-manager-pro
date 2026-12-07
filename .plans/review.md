# Code Review: Protected Data Folder Access, File Opening & UFM Built-in Elevated Access

## Summary
The overall architecture is clean and well-layered (pure-Kotlin `ProtectedStagingPolicy`, `LocalAdbIpFilter`, and `ElevatedAccessResolver` with zero `android.util.Log` calls; `UFMStandard` Mobile + TV 3-state focus dialogs; zero Fragment concrete Activity casts; proper `SettingsBackupManager` device-local key exclusion; and green unit tests & builds). However, the 4-layer parallel review uncovered **12 Critical** and **16 Major** defects—most notably UID 2000 SELinux incompatibility with `context.cacheDir` on the Shizuku/Porter/Shevery fallback, potential truncation in Local ADB `exec:` streaming, missing per-path locking in `ProtectedFileStagingManager`, `NsdManager.resolveService` concurrency failures on API 30–33, `UfmFileProvider` path canonicalization / `.meta.json` exposure, `TextViewerActivity` "Save As" silent overwrite, and lifecycle/dialog guards—that must be fixed before moving to `/securitycheck`.

---

## Findings

### 🔴 Critical

1. **`ShizukuShellWrapper.kt:568-578, 623-629` & `ProtectedFileStagingManager.kt:246` — Shizuku/Porter/Shevery (UID 2000) cannot read or write `context.cacheDir`**
   - On non-root Shizuku/Porter/Shevery setups, the shell runs as UID 2000 (`shell`). Android DAC (`0700` on `/data/user/0/<pkg>`) and SELinux block UID 2000 from accessing `context.cacheDir`, so `cp '$safeSrc' '$safeDest'` and `cp '$safeSrc' '$safeTemp'` fail with `Permission denied` whenever Local Wireless ADB is not active.
   - *Suggested fix:* Transfer through a UID-2000-accessible intermediate directory (e.g., `context.externalCacheDir` via `getWorkingPath`, cleaned up immediately) and copy into/out of app-private `cacheDir` using UFM's own UID.

2. **`ShizukuShellWrapper.kt:537-565, 597-620` — Potential silent truncation/corruption in Local ADB `exec:` streaming**
   - `copyToLocalFile` returns `true` whenever `destFile.exists()` even if `cat` failed or dropped mid-stream (producing a 0-byte/truncated file). `writeFromLocalFile` closes `cat > '$safeTemp'` and immediately runs `mv -f '$safeTemp' '$safeDest'` on a second stream without verifying that `cat` flushed or that `$safeTemp` size matches `srcFile.length()`, risking atomic overwrite with a truncated file.
   - *Suggested fix:* Verify written byte count against `srcFile.length()` (and `stat -c %s '$safeTemp'` before `mv -f`) and verify `destFile.length()` against expected size / non-error status in `copyToLocalFile`.

3. **`ProtectedFileStagingManager.kt:220-387, 417-490, 518-629` — Missing per-path locking (concurrent staging/save-back/cleanup races)**
   - No per-path `Mutex` guards `stageFile`, `saveBack`, `cleanupBuiltInViewerFile`, and `cleanupStaleStaging`. Active copies can be deleted mid-copy by `cleanupStaleStaging` (which deletes dirs with `meta == null`), concurrent opens corrupt the same staged file, and `OnCloseListener` + `onResume` can race on `saveBack`.
   - *Suggested fix:* Add a per-path `ConcurrentHashMap<String, Mutex>` guarding all operations per `originalPath`, write staged files to `.tmp` before renaming + writing `.meta.json`, and skip locked/recent dirs during cleanup.

4. **`ProtectedFileStagingManager.kt:564-582` — Unconditional deletion on failed `saveBack` in `cleanupBuiltInViewerFile`**
   - When `isModified(meta)` is `true`, `cleanupBuiltInViewerFile` ignores the `Result<Unit>` from `saveBack(...)` and unconditionally executes `parentDir?.deleteRecursively()`, destroying unsynced edits if save-back fails.
   - *Suggested fix:* Only delete `parentDir` and evict map entries when `!isModified(meta)` or `saveBack(...)` returns `isSuccess`.

5. **`ProtectedFileStagingManager.kt:260-276` — `stageFile` silently overwrites unsynced local edits**
   - Cache reuse checks `!isModified(existing)`, so if unsynced user edits exist in `stagedFile`, `stageFile` falls through and overwrites them with the original file.
   - *Suggested fix:* If `isModified(existing)` is true and `!force`, return the existing modified staged copy (or sync back first) instead of overwriting it.

6. **`UfmFileProvider.kt:41-87, 190-220, 295-319` — Path canonicalization bypass & `.meta.json` exposure**
   - `resolveFileFromUri` constructs `File(...)` directly from `uri.path` without `.canonicalFile` containment checks (and includes `else -> File(uriPath)`), and Case 2b can serve `.meta.json` if requested under `/cache/protected_staging/<hash>/.meta.json`.
   - *Suggested fix:* Canonicalize resolved files, enforce strict containment inside their configured root directory, reject `file.name == ".meta.json"`, and remove the `else -> File(uriPath)` fallback.

7. **`ShizukuShellWrapper.kt:344` — Shell injection via unescaped `uuid` in `resolveSdPrefix`**
   - `uuid` extracted from `/storage/<uuid>` is interpolated directly into single quotes (`test -d '$cand/Android'`) without escaping single quotes.
   - *Suggested fix:* Escape `cand` with `cand.replace("'", "'\\''")` before shell interpolation.

8. **`LocalAdbDiscovery.kt:150-164` — `NsdManager.resolveService` concurrency failure (`FAILURE_ALREADY_ACTIVE`) on API 30–33**
   - Calling `nsdManager.resolveService(...)` concurrently on Android 11–13 triggers `FAILURE_ALREADY_ACTIVE` when multiple LAN devices advertise `_adb-tls-*`, silently dropping the local device's endpoint.
   - *Suggested fix:* Serialize `resolveService` calls on API < 34 using a queue (`ArrayDeque`) + `isResolving` flag.

9. **`LocalAdbDiscovery.kt:127-148, 193-214` — Async race leaking `ServiceInfoCallback` on API 34+**
   - `onServiceFound` can still fire after `awaitClose` clears `activeInfoCallbacks` and shuts down `callbackExecutor`.
   - *Suggested fix:* Guard callback registration with an `AtomicBoolean` `isClosed` flag inside `synchronized(activeInfoCallbacks)`.

10. **`LocalAdbPairingReceiver.kt:26` & `LocalAdbPairingService.kt:50-59, 86-103` — Background `startService()` crash & FGS lifecycle guards**
    - `LocalAdbPairingReceiver.onReceive` calls `context.startService(submitIntent)` without `try/catch`; if the service already timed out while the user is in Settings, Android throws `IllegalStateException`. `LocalAdbPairingService.start()` also lacks a `ForegroundServiceStartNotAllowedException` guard, and `ACTION_CANCEL` / `ACTION_SUBMIT_CODE` don't guard foreground promotion if started cold.
    - *Suggested fix:* Wrap `startService` / `startForegroundService` in `try/catch`, promote/dismiss cleanly if the service is no longer running.

11. **`LocalElevatedAdbManager.kt:84-95, 206-215, 236-285` — Socket leak on timeout, unguarded `disconnect()` race, and `runBlocking(Dispatchers.IO)` thread-pool starvation**
    - If `tryConnectEndpoint` times out before `AdbConnection` stores the socket, the worker thread finishes `candidate.connect()` without closing `candidate`. `disconnect()`/`forgetPairing()` mutate `pooledConnection` outside `connectMutex` (and `disconnect()` leaves `_state` stale as `CONNECTED`). `ensureConnectedBlocking` calls `runBlocking(Dispatchers.IO)` even when already on `Dispatchers.IO`.
    - *Suggested fix:* Close `candidate` inside the worker thread if `!cont.isActive`; guard `disconnectIfSame`/`forgetPairing` with `connectMutex` + epoch counter and update `_state`; avoid nested `runBlocking(Dispatchers.IO)`.

12. **`TextViewerActivity.kt:808-816`, `ProtectedFileOpener.kt:154, 189-195`, & 5 Activities' `syncAllPendingAsync` callbacks — Save As silent overwrite / Scoped Storage & unguarded Activity UI callbacks**
    - `TextViewerActivity` `onSaveAs` writes directly to `Environment.getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS)` without checking `exists()` (silently overwriting existing files, failing on Scoped Storage, and setting `isModified = false` while leaving `isEditMode = true`).
    - `ProtectedFileOpener` calls `progressDialog?.dismiss()` outside `runCatching` and swallows `CancellationException`.
    - All 5 Activities (`FileBrowserActivity.kt:810`, `SearchActivity.kt:228`, `StorageAnalyzerActivity.kt:225`, `CategoryFilesActivity.kt:193`, `StorageBrowserActivity.kt:1493`) update Snackbar/Toast in `syncAllPendingAsync` without checking `if (!isFinishing && !isDestroyed)`.
    - *Suggested fix:* Use `showSaveDialog()` / unique filename or `MediaStore.Downloads` for `onSaveAs` without clearing `isModified` for the original file; clean up `progressDialog` in `finally` with `runCatching` and rethrow `CancellationException`; guard all 5 Activity callbacks with `if (!isFinishing && !isDestroyed)` (and `isAdded && view != null` in `FileBrowserFragment`).

---

### 🟠 Major

1. **`ElevatedAccessResolver.kt:47-56` & `ElevatedAccessActivity.kt:448-454, 720-740` — Disabled `UFM_BUILTIN` can show `CONNECTED` and hijack the hero card**
   - `localAdbState` resolves to `CONNECTED` even when `isLocalAdbEnabled == false`, `reconnectLocalAdb`/`forgetPairing` don't reset `setLocalAdbEnabled(true)`, and `heroManagerFor` picks the first `CONNECTED` manager without requiring `isActiveBackend`.
   - *Suggested fix:* Gate `CONNECTED` on `probe.isLocalAdbEnabled()`, re-enable on Reconnect/Forget, and prefer `CONNECTED && isActiveBackend` in `heroManagerFor`.

2. **`AdbPairingTvActivity.kt:39-85, 291-317, 350` — Missing auto-discovery, hidden PIN UI, premature `markPaired`, and 4s remote delay in `EXTRA_LOCAL_ELEVATED_MODE`**
   - `isLocalElevatedMode` doesn't pre-fill local host/port via `LocalAdbDiscovery.observePairingService` or reveal PIN boxes; tapping Connect No PIN calls `markPaired` *before* `ensureConnected` succeeds; `saveTarget` saves the ephemeral pairing port; failure calls `adbManager.disconnectExplicit()`; and remote pairing runs a 4-second local NSD scan before checking `isLocalDeviceAddress`.
   - *Suggested fix:* Observe local `_adb-tls-pairing._tcp` in `onCreate` when `isLocalElevatedMode`, only `markPaired` on success, check `isLocalDeviceAddress` before NSD discovery, and skip `adbManager.disconnectExplicit()` in local elevated mode.

3. **`LocalAdbPairingService.kt:135-139, 146-170, 256-298` — Repeated NSD `onServiceUpdated` clobbers Direct Reply / in-progress / retry notifications**
   - `discoveryJob` updates the notification on every `onServiceUpdated` emission without deduplicating `host:port` or checking whether pairing is already submitting/retrying, and `buildPairingFoundNotification` lacks `setOnlyAlertOnce(true)`.
   - *Suggested fix:* Deduplicate emitted endpoints, ignore discovery updates while pairing is in progress, and set `setOnlyAlertOnce(true)` on non-retry updates.

4. **`LocalAdbDiscovery.kt:133-136` — `hostAddresses.firstOrNull()` on API 34+ can pick IPv6 link-local over IPv4**
   - *Suggested fix:* Filter all `updatedInfo.hostAddresses` against local device IPs and prefer `Inet4Address`.

5. **`LocalElevatedAdbManager.kt:130-142` — `PairingConnectionCtx.start()` has no timeout or cancellation**
   - *Suggested fix:* Wrap `ctx.start()` in `withTimeoutOrNull` + `suspendCancellableCoroutine` with `invokeOnCancellation { ctx.close() }`.

6. **`AdbPairingActivity.kt:304-307`, `AdbPairingTvActivity.kt:309-312`, & `ElevatedAccessActivity.kt:252, 347, 788, 849, 989, 1014, 1034` — Swallowing `CancellationException`**
   - *Suggested fix:* Explicitly rethrow `CancellationException` before catching generic `Exception`/`Throwable`.

7. **`ElevatedAccessActivity.kt:331-351, 766-798, 954-968` & `ProtectedAccessDialog.kt:24-135` — Concurrent `refresh()` race, uncancelled disconnect switch, and untracked dialogs (`WindowLeaked`)**
   - `refresh()` doesn't cancel prior in-flight `refreshJob`; pressing Back on disconnect confirmation leaves `switchAppAccess` visually OFF; dialogs aren't tracked/dismissed in `onDestroy()`.
   - *Suggested fix:* Cancel previous `refreshJob`, add `setOnCancelListener { refresh() }` on disconnect confirmation, and return/track `AlertDialog?` for `onDestroy()` dismissal.

8. **`dialog_protected_save_error(_tv).xml` & `dialog_protected_access(_tv).xml` — Missing `ScrollView`/`NestedScrollView` wrapper (UFMStandard §5)**
   - 3–4 stacked buttons + dynamic multi-line message inside a plain `LinearLayout` can clip off-screen on landscape phones, large font scales, or 720p TVs.
   - *Suggested fix:* Wrap dialog content in a `NestedScrollView` with `android:fillViewport="true"`, `android:scrollbars="vertical"`, `android:fadeScrollbars="true"`.

9. **`ProtectedFileStagingManager.kt:477-483, 524-538` — Stale `.meta.json` baseline after process restart causes infinite re-sync**
   - `saveBack` only updates `.meta.json` if `activeByOriginal[originalPath]` is populated (which is empty after a process restart during `syncAllPendingAsync`).
   - *Suggested fix:* Use `resolveMetaForOriginal(context, originalPath)` inside `saveBack`.

10. **`ProtectedFileStagingManager.kt:230-240, 541-545` & `UfmApplication.kt:800-806` — `RootStagingManager.cleanupOldStaging()` is never called & Root built-in viewer files aren't cleaned up**
    - *Suggested fix:* Call `RootStagingManager.cleanupOldStaging(appCtx)` inside `ProtectedFileStagingManager.syncAllPendingAsync` and clean up `root_staging` built-in viewer entries on finish.

11. **`ProtectedFileStagingManager.kt:437-460` — Root fallback `saveBack` leaks temp file on failed `mv` and doesn't restore POSIX/SELinux attributes**
    - *Suggested fix:* Delete `tempDest` whenever `mvCode != 0` and capture/restore mode/owner/group/SELinux context (matching `RootStagingManager`).

12. **`UfmFileProvider.kt:76-87, 108-116, 218-235` — Duplicate failed staging attempt & `SIZE = 0L` in `query()` for un-staged protected URIs**
    - *Suggested fix:* Skip repeating Case 2c staging in Case 3 if Case 2c already attempted it; use `ProtectedFileStagingManager.getStagedOrOriginalSize` in `query()` for protected external URIs.

13. **`FileViewerRouter.kt:301-318` — Unbounded growth in `stagedHandlesByPath` & `null` backend fallback**
    - `stagedHandlesByPath` never removes entries; fallback `resolveProtectedExtras` returns `null` backend causing `TextViewerActivity` to default to `SHIZUKU` even for `SAF`/`ROOT`/`UFM_BUILTIN`.
    - *Suggested fix:* Evict/cap `stagedHandlesByPath` (and clear on `cleanupBuiltInViewerFile`), and read persisted `backend` from `ProtectedFileStagingManager.getBackendForStagedPath(...)`.

14. **`TextViewerActivity.kt:678-680, 765-821` — Staged file overwritten before `saveBack` & `onReauthorize` ignores Root paths**
    - Writing to staged file before `saveBack` leaves it dirty if the user cancels on failure; `onReauthorize` always opens `ElevatedAccessActivity` even for `ROOT` paths; saving under a new name via `showSaveDialog()` writes into `cacheDir/protected_staging/`.
    - *Suggested fix:* Stage editor content to a temp file before `saveBack` (only updating staged baseline on success), route `ROOT` paths to `SettingsActivity` in `onReauthorize`, and redirect Save-As parent dir out of `protected_staging`.

15. **`ProtectedFileOpener.kt:124-132` — `isBuiltInViewer` misclassified when user chooses an external app**
    - `isBuiltIn` is computed from file extension before `DefaultOpenManager` / "Open With" chooser runs.
    - *Suggested fix:* Update `.meta.json` `isBuiltInViewer = false` inside `FileViewerRouter.openWithExternalApp(...)` when handed off to an external app.

16. **`FileBrowserFragment.kt:3713` — `onRequestSaf` callback unguarded against Fragment detachment**
    - *Suggested fix:* Guard with `if (!isAdded) return@openFile` (or `if (isAdded) launchSafTreePicker(...)`).

---

### 🟡 Minor
- **`LocalElevatedAdbManager.kt:143-144`**: Reverse `markPaired(context)` and `pairingActive = false` so `_state` doesn't transiently stay `SEARCHING_PAIRING`.
- **`LocalElevatedAdbManager.kt:124-127, 299`**: Validate `host.isNotBlank()` / `port in 1..65535` in `pair()`; use randomized exit marker in `executeOnce()`.
- **`LocalAdbDiscovery.kt:106`**: Allocate `callbackExecutor` lazily only on API 34+.
- **`ProtectedFileStagingManager.kt:256, 291, 492, 656`**: Remove unused `val safeSrc`; capture `context.applicationContext` in `syncBackAsync`; avoid `Long` overflow in `InsufficientStorageException` message; query SAF `COLUMN_LAST_MODIFIED` for cache reuse.
- **`ShizukuShellWrapper.kt:183-186, 500-502, 569-578`**: Tighten `isProtectedPath` boundary check (`/Android/data` or `/Android/data/`); only run `chmod` in `copy()` when `code == 0`; check `isCancelled()` in Porter fallback.
- **`UfmFileProvider.kt:53, 64, 121-160`**: Attach `OnCloseListener` only when `mode` includes write (`w`), and prefer `startsWith("/cache/...")` over `.contains(...)`.
- **`ProtectedFileOpener.kt:133-150, 169-187`**: Throttle `runOnUiThread` progress updates (~50–100 ms) with `!isFinishing && !isDestroyed`; distinguish `SecurityException` from generic `IOException` for `wasRevoked`.
- **`StorageBrowserActivity.kt:3663`**: Use `R.string.no_app_found_to_open_this_file_type` (consistent with other 4 entry points).
- **`StorageAnalyzerActivity.kt:1115-1120`**: Also allow SAF paths when `!f.exists()`.
- **`ElevatedAccessActivity.kt:634, 448-454`**: Show a Local Wireless ADB permission label in Service Info for `UFM_BUILTIN`; prioritize `SEARCHING_PAIRING` in `heroManagerFor`; clean up unused imports/fields.
- **`ElevatedAccessRenderer.kt:272`** & **`dialog_protected_staging_progress(_tv).xml:29`**: Replace `else` with exhaustive `ServiceState` branches; replace deprecated `android:singleLine="true"` with `android:maxLines="1"`.
- **`ElevatedAccessPreferenceManager.kt:36-46`**: Delegate `isLocalAdbEnabled`/`setLocalAdbEnabled` to `isManagerEnabled(ctx, ElevatedManager.UFM_BUILTIN)`.

---

### 🔵 Suggestions
- Expand unit test coverage in `ElevatedAccessResolverTest`, `ProtectedStagingPolicyTest`, and `LocalAdbDiscoveryFilterTest` (e.g., `localAdbEnabled = false` fallback, `Long.MAX_VALUE` overflow & exact TTL/LRU boundaries, whitespace/uppercase IPv6 zone-ID normalization).
- Update stale KDoc comments in `ElevatedManager.kt`, `ElevatedAccessState.kt`, and `ElevatedAccessRenderer.kt` that still say "three managers" / "Porter is first".

---

## Checklist Coverage
- **Kotlin Correctness:** Findings in `LocalElevatedAdbManager`, `ProtectedFileStagingManager`, `ShizukuShellWrapper`, `TextViewerActivity`.
- **Coroutines & Flow:** `repeatOnLifecycle` clean; findings in `CancellationException` swallowing, `runBlocking(Dispatchers.IO)`, concurrent `refresh()`, and `PairingConnectionCtx` timeout.
- **XML Views, Layouts & UFMStandard:** TV 3-state focus & Colorblind Palette **clean**; finding for missing `NestedScrollView` on 2 tall dialog pairs.
- **Android Lifecycle & Architecture:** Zero Fragment concrete Activity casts (**clean**); findings for `syncAllPendingAsync` Activity guards, untracked dialogs, and `FileBrowserFragment` `onRequestSaf` detachment guard.
- **UFM Conventions, Flavours & R8:** `SettingsBackupManager` device-local key exclusion, strings/translations, and flavour overrides **clean**.
- **Tests:** Plain-JUnit `android.util.Log` constraint **clean**; suggestions for edge-case test additions.

---

## Verdict
**Approved — All Critical (12), Major (16), Minor, and Suggestion findings have been resolved and verified:**
- **Local Wireless ADB & Pairing:** Serialized `NsdManager.resolveService` on API 30–33, added `AtomicBoolean` close guard + IPv4 preference + lazy API 34+ executor in `LocalAdbDiscovery`; added pairing timeout/cancellation, socket leak fix, epoch-synchronized `disconnectIfSame`/`forgetPairing`, and randomized exit marker in `LocalElevatedAdbManager`; added background `startService` / FGS guards and notification deduplication in `LocalAdbPairingService`/`Receiver`; wired `EXTRA_LOCAL_ELEVATED_MODE` auto-discovery, safe `markPaired`, and remote NSD guard in `AdbPairingTvActivity` & `AdbPairingActivity`.
- **Staging, Shell Wrapper & Provider:** Added UID-2000 `externalCacheDir` bridge for Porter/Shizuku/Shevery + Local ADB byte-count verification before `mv -f` + `resolveSdPrefix` escaping + boundary-safe `isProtectedPath` in `ShizukuShellWrapper`; added per-path `Mutex`, atomic `.tmp` staging, never-overwrite-modified, never-delete-on-failed-saveBack, post-restart `.meta.json` baseline updates, Root POSIX/SELinux preservation, and `RootStagingManager.cleanupOldStaging` in `ProtectedFileStagingManager`; added canonical path containment, `.meta.json` rejection, write-only `OnCloseListener`, and `getStagedOrOriginalSize` in `UfmFileProvider`.
- **UI, Dialogs, Viewers & Entry Points:** Fixed disabled `UFM_BUILTIN` hero/resolver state, `refreshJob` cancellation, dialog lifecycle tracking, `NestedScrollView` wrappers on tall glass dialogs, Scoped-Storage-safe `Save As` + temp-staged save-back in `TextViewerActivity`, `finally` dialog dismissal & throttled progress in `ProtectedFileOpener`, bounded `stagedHandlesByPath` + external-app marking in `FileViewerRouter`, and lifecycle guards across all 6 entry points.
- **Verification:** Expanded unit tests (`ElevatedAccessResolverTest`, `ProtectedStagingPolicyTest`, `LocalAdbDiscoveryFilterTest`, `ShizukuShellWrapperTest`) all pass, and `assembleMobileGoogleDebug` builds cleanly. Ready for `/securitycheck`.
