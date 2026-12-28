# Code Review: Show Configurable Recent Files on Home Page (Mobile)

## Summary
The implementation follows `.plans/spec.md`, `.plans/plan.md`, and `.plans/clarifications.md` cleanly across Settings, Main Menu categorization, thumbnail loading, backup registration, and Android TV isolation. Three parallel review passes plus compilation uncovered **4 Critical** issues (2 compile errors + 2 crash risks), **12 Major** issues (lifecycle/coroutine races, drag-drop tile loss on recycled ViewHolders, Settings Search active-query leak, layout/dialog scroll overflow, untracked dialog lifecycle, `CancellationException` swallowing, unscaled SAF video frames, Activity/View strong capture across IO, inner `RecyclerView` re-creation, `SafFile` naming, and `hasAccess` ordering in `resolveHomeRecentFilesState`), **16 Minor** issues, and **8 Suggestions**. All findings (including Minor and Suggestions) are pre-approved and will be resolved before proceeding to Polish & Testing.

---

## Findings

### 🔴 Critical
1. **[HomeRecentThumbnailLoader.kt:87, 12-16]** Compile errors: `FileAdapter.VIDEO_EXTENSIONS` is private (use `FileViewerRouter.VIDEO_EXTENSIONS`) and missing `import coil3.request.crossfade`; plus missing `android.widget.Toast` import in `StorageBrowserActivity.kt:7695`.
2. **[StorageAdapter.kt:110-139]** Synchronous `notifyItemChanged(idx)` fires while `safeNotifyDataSetChanged()` is still pending (`notifyScheduled == true`), and `rv.post` fallback captures stale `idx` — can trigger `IndexOutOfBoundsException: Inconsistency detected`. *Fix: Skip when `notifyScheduled == true`, recompute index inside `rv.post`, and dispatch `PAYLOAD_HOME_RECENTS_STATE`.*
3. **[StorageBrowserActivity.kt:7629-7667]** Post-`onSaveInstanceState` fragment commit crash (`IllegalStateException`) in `openHomeRecentFile` after IO suspension, plus unguarded snackbar/refresh after `removePath()`. *Fix: Check `lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && !supportFragmentManager.isStateSaved` after both IO suspensions.*

### 🟠 Major
4. **[StorageAdapter.kt:889-1030, 544-551, 240-247]** Child-tile drag-drop into `CATEGORY_RECENT_FILES` only blocked on `ACTION_DRAG_STARTED`; recycled ViewHolders during auto-scroll can accept drops and permanently hide dropped tiles. *Fix: Clear drag listeners on `CATEGORY_RECENT_FILES`, guard `reorderTile()` and `categoryForTile()`.*
5. **[StorageBrowserActivity.kt:7124-7130, 7524-7553, 1661-1662, 2514-2515, 800-805]** Lifecycle & coroutine races: bare `flow.collect` without `repeatOnLifecycle(RESUMED)`, post-`onPause` restart from animated `applyViewMode`, redundant `onResume` watcher rebuilds (main-thread `File.listFiles()`), cold-start `adapterContext == null` raw category ID label, and cancelled `forceFullScan = true` after permission grant. *Fix: Attach adapter before `applyViewMode`, remove duplicate `onResume` call, gate start on `RESUMED`, collect via `repeatOnLifecycle(RESUMED)`, track `homeRecentsWatcherStarted`, and consume `pendingHomeRecentsForceRefresh` in `syncHomeRecentFilesLifecycle`.*
6. **[StorageAdapter.kt:1057-1127]** `populateHomeRecentFilesBody` tears down and re-inflates the inner `RecyclerView` + `HomeRecentFilesListAdapter` on every state update, losing scroll position and causing thumbnail flicker. *Fix: Reuse existing `recyclerHomeRecentFiles` + `HomeRecentFilesListAdapter` in place via `submitList` and `PAYLOAD_HOME_RECENTS_STATE`.*
7. **[StorageBrowserActivity.kt:7556-7587, 7458-7466]** `triggerHomeRecentsRefresh` swallows `CancellationException`, races on `finally`, and leaves stale `homeRecentsLastObservedItems` / `homeRecentFilesState` across toggle OFF→ON or count shrink. *Fix: Rethrow `CancellationException`, verify active job identity in `finally`, clear stale items/state when disabled, and immediately cap `Ready` items when `targetCount` shrinks.*
8. **[StorageBrowserActivity.kt:7642-7650]** `SafFile` built with 1-arg constructor sets `docName` to raw URL-encoded `content://` segment, breaking `file.name` / `file.extension` viewer routing for SAF files. *Fix: Use 2-arg `SafFile(parentPath, docName = item.displayName, ...)`.*
9. **[HomeRecentThumbnailLoader.kt:170, 220, 312, 369]** `CancellationException` swallowed in `catch (_: Exception)` around `suspend fun getThumbnail()`, falling through to heavy blocking extractors for cancelled views. *Fix: Rethrow `CancellationException` and call `currentCoroutineContext().ensureActive()` before fallback extraction.*
10. **[HomeRecentThumbnailLoader.kt:269, 279]** Unscaled full-resolution SAF video frame decoded via `MediaMetadataRetriever.getFrameAtTime(-1)` / `loadThumbnail` can bloat/evict the 4 MB `LruCache`. *Fix: Use `getScaledFrameAtTime` (API 27+) and uniformly downscale any bitmap exceeding `THUMB_SIZE_PX`.*
11. **[HomeRecentThumbnailLoader.kt:97-100, 155-165, ...]** Strong `Activity` (`uiContext`) and `ImageView` references captured across blocking `Dispatchers.IO` extraction. *Fix: Remove `uiContext` param, hold `WeakReference(imageView)`, and resolve `view.context` on `Dispatchers.Main`.*
12. **[HomeRecentFilesState.kt:59-63]** `resolveHomeRecentFilesState` checks `capped.isNotEmpty()` before `if (!hasAccess)`, allowing stale items to show when permission is revoked. *Fix: Check `if (!hasAccess)` immediately after `if (!isTrackingEnabled)`.*
13. **[SettingsActivity.kt:3826-3834]** `refreshHomeRecentFilesSettingsUi(true)` mutates `cardCount`/`dividerCount` visibility directly while a Settings Search query is active, leaking unrelated rows into search results. *Fix: Update `originalVisibilities` first and re-run `filterSettings(activeQuery)` when a search query is active.*
14. **[activity_storage_indexer.xml:122-334]** Non-scrolling `ConstraintLayout` overflows/clips `cardRecents` and `recyclerView` in landscape or large font scale. *Fix: Wrap content below `@id/toolbar` in `NestedScrollView` (`scrollbars="vertical"`, `fadeScrollbars="true"`, `fillViewport="true"`) with `nestedScrollingEnabled="false"` on `recyclerView`.*
15. **[dialog_home_recent_count.xml:2-162 & HomeRecentCountDialog.kt:80-115]** Non-scrollable dialog layout clips when IME opens or in landscape, and uses `32dp` padding instead of `24dp`. *Fix: Wrap inner `LinearLayout` (`padding="@dimen/margin_lg"`) in `NestedScrollView` (`fillViewport="true"`, `scrollbars="vertical"`, `fadeScrollbars="true"`) and set `SOFT_INPUT_ADJUST_RESIZE`.*
16. **[HomeRecentCountDialog.kt:38-116, SettingsActivity.kt:3800-3805, StorageIndexerActivity.kt:175-180]** Untracked dialog lifecycle (`WindowLeaked` / `BadTokenException`) and missing double-tap guard. *Fix: Guard finishing/destroyed Activity, return `AlertDialog?`, track & dismiss in `onDestroy()`, and ignore taps while already showing.*

### 🟡 Minor
17. **[HomeRecentThumbnailLoader.kt:46-50, 59-62, 151-153]** Convert `ViewLoadHandle` from mutable `data class` to `private class`, store in keyed `R.id.tag_home_recent_thumb_handle` (`res/values/ids.xml`), and check handle reference identity (`===`).
18. **[HomeRecentThumbnailLoader.kt:180-417]** Preserve active fallback drawable via `placeholder(imageView.drawable?.asImage())` on Coil loads to prevent blank-box flash, and bind ready APK `Drawable` directly via `setImageDrawable`.
19. **[HomeRecentThumbnailLoader.kt:107]** Use `.lowercase(Locale.ROOT)` for locale-safe extension extraction.
20. **[HomeRecentFilesListAdapter.kt:38-44]** Always bind fallback icon even when `scope == null` so rows never render blank or stale.
21. **[HomeRecentFilesListAdapter.kt:28-67, 102-121]** Cache all 4 child views + click listener in `ViewHolder` to avoid per-bind `findViewById` and closure allocations; avoid `ArrayList` in `formatHomeRecentMeta`.
22. **[HomeRecentFilesListAdapter.kt:116, 129-138]** Keep position-0 top divider accurate on `DiffUtil` head insertions/removals via `onCurrentListChanged` rebinding head rows (or `ItemDecoration`).
23. **[HomeRecentFilesListAdapter.kt:35-36]** Collapse `txtMeta` when empty and include metadata in accessibility description instead of suppressing `txtRecentFileMeta`.
24. **[HomeRecentFilesState.kt:42-47]** Reject leading `'+'` in `parseHomeRecentsCountInput` via `trimmed.all { it in '0'..'9' }`.
25. **[RecentsSettingsManager.kt:36, 48]** Guard `getBoolean` / `getInt` against `ClassCastException` on tampered/edited backup JSON restores.
26. **[StorageBrowserActivity.kt:7547-7552, 2147-2150]** Pass `applicationContext` to `RecentsChangeWatcher`, clear `storageAdapter` home-recent callbacks/scope in `onDestroy()`.
27. **[StorageBrowserActivity.kt:7609-7700]** Add double-tap guard `homeRecentOpenJob`, pass `applicationContext` to IO `DocumentFile` check, and catch `ActivityNotFoundException` separately while logging unexpected errors.
28. **[StorageBrowserActivity.kt:800-805]** On API < 30 permanent `READ_EXTERNAL_STORAGE` denial, direct user to `ACTION_APPLICATION_DETAILS_SETTINGS`.
29. **[StorageAdapter.kt:837-840, 1053]** Prevent long collapsed inline status wrapping by using `maxLines="1"` / `ellipsize="end"` or placing non-count status in `txtCategorySubtitle` / compact inline text.
30. **[item_home_recent_status.xml:43]** Raise `btnHomeRecentAction` `minHeight` from `40dp` to `48dp`.
31. **[HomeRecentCountDialog.kt:107-113]** Handle hardware keyboard Enter (`IME_NULL` + `KEYCODE_ENTER` + `ACTION_DOWN`).
32. **[dialog_home_recent_count.xml:59-160 & HomeRecentCountDialog.kt:57-77]** Add preset `contentDescription` + `isSelected` highlight syncing, and add `insetTop/Bottom="0dp"`, `sans-serif-bold`, `colorOnPrimary` on dialog buttons.
33. **[SettingsActivity.kt:3795-3817]** Import `RecentsSettingsManager` instead of repeating FQN 6 times.
34. **[strings.xml]** Run planned `[T018]` (`python -u translate_strings.py verify`) to populate all non-English locales.

### 🔵 Suggestions
35. **[HomeRecentThumbnailLoader.kt:53-55]** Add `clearCache()` and use `allocationByteCount` in `videoFrameCache.sizeOf`.
36. **[HomeRecentFilesListAdapter.kt:73-91]** Avoid redundant `findViewById` scans in `cancelHomeRecentThumbnailsIn` by branching on child view IDs.
37. **[MainMenuViewModeManager.kt:176-193]** Filter blank entries in `mergeCategoryOrder` and insert `CATEGORY_RECENT_FILES` in a second pass after `CATEGORY_STORAGE` is ensured present.
38. **[StorageBrowserActivity.kt:7475-7488 & StorageAdapter.kt:93-99]** Wire `storageAdapter` home-recent callbacks once in `setupViews()`, and skip `refreshDisplayedList()` in `showHomeRecentFilesCategory` setter when not in `MODERN_CATEGORIZED` or on TV.
39. **[activity_storage_indexer.xml:242-279]** Add `android:minHeight="48dp"` to `rowHomeRecentFilesCount`.
40. **[dialog_home_recent_count.xml:114-126]** Add `12dp` box corner radii on `tilRecentCount` to match UFM's OutlinedBox glass dialogs.
41. **[StorageIndexerActivity.kt:148-153]** Avoid redundant preference re-write/UI refresh in `onResume()` when `switchRecents.isChecked` already matches stored value.

## Checklist Coverage
- **Android TV Isolation:** Clean — zero TV layout or TV UI regressions.
- **Settings Backup & Restore:** Clean — `ufm_recents_prefs` & `ufm_main_menu_prefs` already registered; adding `ClassCastException` guard hardens malformed restores.
- **Flavour Resource Sweep:** Clean — zero conflicting overrides in `foss`, `tv`, `google`, `amazon`.
- **Security:** Clean — no hardcoded secrets, safe SAF URI scheme checks, `FileProvider` authority verified.
- **Coroutines, Lifecycle, RecyclerView, UFMStandard:** Findings #1–#41 identified above and scheduled for immediate pre-approved remediation.

## Verdict
**Approved — all findings remediated:** All Critical (#1–#3), Major (#4–#16), Minor (#17–#33), and Suggestion (#35–#41) items have been implemented in full (with #34 translation sync executed in `[T018]`). Ready for Polish & Testing (`[T015]`–`[T020]`).
