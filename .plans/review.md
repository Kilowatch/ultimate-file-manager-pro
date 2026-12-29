# Code Review: Usability, UI Consistency & Navigation Polish Pack (6 Enhancements)

## Summary
Audited all 6 feature tracks (Tracks A–F) across Kotlin source files, Mobile/TV XML layouts, and FOSS flavour overrides against the `/review` and `/securitycheck` checklists. Overall quality is high: **0 Critical issues**, **0 runtime `ClassCastException` risks** across all 113 `MaterialSwitch` IDs, **0 security vulnerabilities**, and clean lifecycle management in `IconTooltipHelper` and `UfmApplication`. Five Major findings (indexing listener cleanup, sequential refresh thread-safety, SAF refresh guard, FOSS `ActivityNotFoundException` fallback, and TV focus highlight on 3 programmatic `rememberRow` dialogs) plus 10 Minor findings and 7 Suggestions were identified and are being fixed immediately (pre-approved per `/tasks` `[T022]`).

## Findings

### 🔴 Critical
None.

### 🟠 Major
1. **[StorageIndexDetailActivity.kt:132-241, StorageIndexerActivity.kt:184-633]** Activity & dialog view leak via uncleaned `IndexingProgressListener` when tapping "Run in Background" and navigating away. — *Fix: Store `activeRefreshListener` on the Activity and detach in `onDestroy()` via `IndexingRepository.removeProgressListener(...)`.*
2. **[StorageIndexerActivity.kt:555-634]** Thread-safety & TOCTOU race when cancelling sequential refresh queue (`cancelled`, `currentListener`, `currentStorageId` accessed across Main and IO threads). — *Fix: Use `AtomicBoolean(false)` for `cancelled` and dispatch `startNext(...)` onto Main thread via `runOnUiThread` with `if (cancelled.get() || isFinishing || isDestroyed) return`.*
3. **[app/src/foss/.../ReviewHelper.kt:34-42]** Uncaught `ActivityNotFoundException` in browser fallback when `FDROID_RATING_ENABLED` is enabled on browserless TV devices. — *Fix: Wrap fallback `startActivity` in `try/catch (ActivityNotFoundException)` with safe Toast fallback.*
4. **[StorageIndexDetailActivity.kt:153-165]** Manual refresh on `saf://` storages is a silent no-op because `firstTimeFullIndex` walks `java.io.File`. — *Fix: Hide `cardRefreshIndex` when `storagePath.startsWith("saf://")`.*
5. **[FileViewerRouter.kt:560-574, NetworkBrowserActivity.kt:6735-6750, NetworkFileOpener.kt:215-230]** Programmatic `rememberRow` lacks TV focus background (`selector_tv_button`) and `tv_button_text_selector` + `isDuplicateParentStateEnabled` on Android TV (and `?attr/selectableItemBackground` on Mobile). — *Fix: Apply TV focus selector + text selector when `DeviceUtils.isTvDevice(context)` and selectable item background on Mobile.*

### 🟡 Minor
1. **[StorageBrowserActivity.kt:4521-4557]** Unpin Undo Snackbar & delayed focus callback lack `isFinishing || isDestroyed` guards, and Snackbar Undo action is unreachable on TV. — *Fix: Add lifecycle guards and use a Toast on TV instead of an unreachable Undo Snackbar.*
2. **[ToolsHubActivity.kt:142-145, 305-378]** `showTvToolOptionsDialog()` dialog is not dismissed in `onDestroy()`, lacks UFMStandard `650dp` width / `sans-serif-bold` primary button, and sets transparent window background inside `setOnShowListener`. — *Fix: Track and `safeDismiss(this)` in `onDestroy()`, apply UFMStandard TV dialog styling and immediate transparent window background.*
3. **[dialog_indexer_pick_storage.xml:55-64, dialog_indexer_pick_storage_tv.xml:9,52-61]** Missing `android:fillViewport="true"` on dialog `ScrollView`s (and `640dp` vs UFMStandard `650dp` on TV). — *Fix: Add `fillViewport="true"`, constrain scroll height so Cancel stays visible, and set TV width to `650dp`.*
4. **[StorageIndexDetailActivity.kt:211,233, StorageIndexerActivity.kt:610,622]** Hardcoded English progress/error strings (`"Indexed $current Files"`, `"Error: ${e.message}"`). — *Fix: Use existing localized string resources.*
5. **[SupportActivity.kt:99-102]** `EXTRA_INITIAL_FORM` re-runs `showForm()` on config change (`savedInstanceState != null`), overwriting typed email. — *Fix: Guard with `if (savedInstanceState == null)`.*
6. **[StorageIndexDetailActivity.kt:68-70]** Missing early `finish()` if `EXTRA_STORAGE_ID` is blank. — *Fix: Add `if (storageId.isBlank()) { finish(); return }`.*
7. **[activity_download_manager.xml:340]** Fixed `android:layout_height="32dp"` on `switchHttpIntercept` risks thumb/ripple clipping. — *Fix: Change to `wrap_content`.*
8. **[item_file_tv.xml:159-164]** `switchToggle` missing `focusable="false" clickable="false"`. — *Fix: Add both attributes so D-pad focus stays on the row.*
9. **[activity_settings_tv.xml:2648,2776]** Fixed `88dp` height on `switchQuickTransfer`/`switchCacheCopy` parent rows. — *Fix: Change to `layout_height="wrap_content"` + `minHeight="88dp"`.*
10. **[UfmApplication.kt:458]** `IconTooltipHelper.attachTooltips(v)` inside `onFragmentViewCreated` is unguarded. — *Fix: Wrap in `try/catch (Throwable)` with `Log.w`.*

### 🔵 Suggestions
1. **[FileIndexingService.kt:193-195]** Await cancelled prior job (`prev?.join()`) at the top of `startManualRefresh` so old/new Room inserts never overlap.
2. **[ToolsHubAdapter.kt:118]** Append localized pinned state to `vh.itemView.contentDescription` on TV when `row.isPinned` is true.
3. **[ToolLauncher.kt:148-155]** Guard `ToolIds.UTIL_SCANNER` on TV (return `false`) and add `FLAG_ACTIVITY_NEW_TASK` when `context !is Activity`.
4. **[SettingsActivity.kt:1452-1453, StorageBrowserActivity.kt:4976,5112]** Update remaining `SwitchCompat` casts to `MaterialSwitch` for consistency.
5. **[SmartSortSheet.kt:560-584, ChecksumDialogFragment.kt:259-297]** Make mobile programmatic switch rows clickable to toggle the switch for better touch ergonomics.

## Checklist Coverage
- **Kotlin Correctness & Coroutines:** Reviewed; Major #1, #2 and Suggestion #1 address all coroutine/listener lifecycle items.
- **XML Views, Layouts & UFMStandard:** Reviewed; 0 `ClassCastException` risks; Major #5 and Minors #2, #3, #7, #8, #9 address all TV focus & zero-clipping items.
- **Security Check (`/securitycheck`):** Clean — strict allowlists on `SupportActivity.EXTRA_INITIAL_FORM` and `ToolLauncher`, all activities `exported="false"`, no open redirects, no hardcoded secrets, safe `MODE_PRIVATE` SharedPreferences.
- **Flavour Overrides & R8:** Clean — zero new dependencies, zero R8 rule changes, zero legacy switches across all flavours.

## Verdict
**Approve with fixes applied** — applying all 5 Major, 10 Minor, and 5 Suggestions immediately before running tests and debug build.
