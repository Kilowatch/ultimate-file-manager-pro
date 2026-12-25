# Code Review: Notification Badges for Favorite Folders (Issue #107)

## Summary
Three parallel review passes audited the core badge engine/worker/notifier, UI/dialogs/TV/lifecycle, and shortcuts/widget/browser hooks. The overall architecture is clean, pure-Kotlin diffing is isolated from Android APIs, RemoteViews compatibility is solid, and `strings.xml` / flavour overrides are clean. However, the review uncovered 5 Critical defects (a compile error in `SettingsBackupManager.performRestore`, missing `::currentDir.isInitialized` guards in `FileBrowserActivity`/`FileBrowserFragment.onPause()`, missing `EXTRA_MOUNT_PATH` in notification deep-links for SD/USB/SAF, and swallowing `CancellationException` in `FavoriteBadgeWorker`), along with Major concurrency, SAF revocation, UI/DiffUtil, Edit Mode overlap, and TV focus issues. All findings (Critical, Major, Minor, and Suggestions) will be fixed immediately before Polish & Testing.

## Findings

### 🔴 Critical
1. **[SettingsBackupManager.kt:971]** Unresolved reference `selectedIds` in `performRestore()` (local variable is `selectedPrefIds`). — *Fix: Use `selectedPrefIds.contains("ufm_favorites_prefs")`.*
2. **[FileBrowserActivity.kt:945-948]** Missing `::currentDir.isInitialized` guard in `onPause()` causes `UninitializedPropertyAccessException` on early pause/finish. — *Fix: Guard with `if (!isCategoryMode && ::currentDir.isInitialized)`.*
3. **[FileBrowserFragment.kt:726-727]** Missing `::currentDir.isInitialized` guard in `onPause()` causes `UninitializedPropertyAccessException` on off-screen tabs or early teardown. — *Fix: Guard with `if (::currentDir.isInitialized)`.*
4. **[FavoriteBadgeNotifier.kt:82-88]** Notification `openIntent` omits `FileBrowserActivity.EXTRA_MOUNT_PATH`, breaking deep-links for SD Card, USB, and SAF favorites (falls back to Internal Storage root). — *Fix: Reuse `FavoriteHomeScreenManager.createLaunchIntent(context, favorite)` so local, SD/USB, and SAF mount paths are resolved identically.*
5. **[FavoriteBadgeWorker.kt:38-41]** `catch (e: Exception)` swallows `kotlinx.coroutines.CancellationException` and returns `Result.retry()`. — *Fix: Rethrow `CancellationException` before `catch (e: Exception)`.*

### 🟠 Major
6. **[FavoriteBadgeManager.kt:28, 177-415]** Unsynchronized concurrent read-modify-write races across `ioScope`, `FavoriteBadgeWorker`, and synchronous callers can resurrect cleared/disabled state. — *Fix: Serialize all state mutations through a `stateLock` (`ReentrantLock`) / single-threaded dispatcher and re-verify favorite eligibility before saving.*
7. **[FavoriteBadgeManager.kt:482-504]** `SafTreeManager.hasTreePermissionForPath` does not check `contentResolver.persistedUriPermissions` for `saf://` paths, and `listFiles` swallows `SecurityException`, so SAF revocation is never detected. — *Fix: Check persisted read URI permissions for the resolved tree URI before listing.*
8. **[FavoriteBadgeDiffEngine.kt:125-140]** `normalizePath` misses `/saf:/`, `/saf:`, `saf:/` forms produced by `File("saf://...").absolutePath` and corrupts `"saf:///"` into `"saf:"`. — *Fix: Mirror `SafFile.cleanSafPath` normalization and preserve `"saf://"`.*
9. **[SettingsBackupManager.kt:894-901]** `ufm_favorite_badge_state` missing from `blockedDeviceLocalPrefs`. — *Fix: Add `"ufm_favorite_badge_state"` to `blockedDeviceLocalPrefs`.*
10. **[FavoriteBadgeNotifier.kt:42-44, 90-95]** 15-bit `requestCode` collision risk when `openIntent` has no unique `data` URI. — *Fix: Set unique `data = Uri.fromParts("ufm-fav-badge", favorite.id, null)` on the notification `Intent`.*
11. **[FavoriteDialogHelper.kt:200-209 & ManageFavoritesActivity.kt:118-121]** `btnMarkSeen` triggers async clear then immediately calls `onUpdated` (stale count + misleading `fav_dest_updated_toast`). — *Fix: Add dedicated `onMarkedSeen` callback invoked after `markFavoriteSeen` completes on `Dispatchers.IO`.*
12. **[FavoriteDialogHelper.kt:71-83]** `showAddFavoriteDialog` never requests `POST_NOTIFICATIONS` on Android 13+ when enabling background notifications. — *Fix: Add `onRequestNotificationPermission` parameter + `ActivityCompat.requestPermissions` fallback when `activity != null`.*
13. **[ManageFavoritesAdapter.kt:27-37, 121-125 & ManageFavoritesActivity.kt:153-163]** External `SharedPreferences` JSON parsing per row in `onBindViewHolder` breaks `DiffUtil` and forces `notifyDataSetChanged()` (risking TV focus loss). — *Fix: Submit `FavoriteUiItem(item, unseenCount)` populated from `getAllUnseenCounts()` once per refresh, diffing both fields.*
14. **[dialog_favorite_destination_tv.xml:372]** Hardcoded `#FF6B6B` breaks ColorblindPalette on TV. — *Fix: Use `?attr/ufmTvErrorRed`.*
15. **[item_storage_grid.xml, item_storage_grid_tv.xml & StorageAdapter.kt]** `txtFavBadgeCount` (`elevation="6dp"`) overlaps `btnHideTile` (X) in Edit Mode. — *Fix: Pass `if (isEditMode) 0 else item.badgeCount` to `bindFavoriteBadge`.*
16. **[FavoriteDialogHelper.kt & ManageFavoritesActivity.kt]** Untracked `AlertDialog` risks `WindowLeaked` on configuration change / destruction. — *Fix: Return `AlertDialog?` and track in `ManageFavoritesActivity.activeDialog` (plus lifecycle-aware dismissal when `activity is LifecycleOwner`).*
17. **[FavoritePosterRenderer.kt:55-65, 77-84]** Unrecycled 640×360 bitmaps in `getPosterUri` / `regeneratePoster`. — *Fix: Recycle bitmap in `finally` after `compress()`.*
18. **[FavoriteHomeScreenManager.kt:215-221, 308]** `pinShortcutOnTv()` ignores `badgeCount`, and `updatePinnedShortcutBadge` skips TV custom-launcher shortcuts. — *Fix: Pass `badgeCount` in `pinShortcutOnTv()` and update shortcuts whenever `isPinnedMobile || (isPinnedTv && isMobilePinSupported(context))`.*

### 🟡 Minor
19. **[FavoriteHomeScreenManager.kt:195-213]** Batch `ShortcutManagerCompat.updateShortcuts()` calls during `refreshAllMonitoredFolders`, and use `item.label.ifBlank { item.path }.take(12)` to prevent `IllegalArgumentException` on blank labels.
20. **[FavoritePosterRenderer.kt:78-82]** Write regenerated poster atomically via temp file + rename.
21. **[widget_item_bookmark.xml:25-51]** Add `android:layout_marginStart="6dp"` on `widget_item_badge` so long ellipsized labels don't touch the pill.
22. **[FavoriteIconComposer.kt & FavoritePosterRenderer.kt]** Remove unused `android.graphics.Rect` imports and rename shadowed `badgeText` in `FavoriteIconComposer.kt:112`.
23. **[FavoriteBadgeManager.kt:305, 353]** Preserve `null` (`prev?.seenNames`) instead of `emptySet()` when marking seen while unmounted with no prior state.
24. **[FavoriteBadgeManager.kt:381-415]** Dispatch shortcut/widget/worker cleanup off the main thread in `onFavoriteDisabledOrRemoved` / `clearAllState`.
25. **[FavoriteBadgeNotifier.kt:116-158]** Set `.setOnlyAlertOnce(true)` + `.setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)` on summary notification, and exclude `sbn.id != notifId` in `cancelNotification`.
26. **[FavoriteBadgeDiffEngine.kt:101]** Use `lowercase(java.util.Locale.ROOT)` in `isTempFileName`.
27. **[FavoriteBadgeManager.kt:445-480]** Enforce `FavoritesManager.isSafeLocalFavoritePath(context, path)` before scanning local folders.
28. **[FavoriteBadgeWorker.kt:38-41]** Cap retries (`if (runAttemptCount < 3) Result.retry() else Result.failure()`).
29. **[activity_manage_favorites.xml & activity_manage_favorites_tv.xml]** Add `android:scrollbars="vertical"`, `android:fadeScrollbars="true"`, and `android:fillViewport="true"` on `NestedScrollView` (UFMStandard §5).
30. **[ManageFavoritesAdapter.kt & StorageAdapter.kt]** Set pluralized TalkBack `contentDescription` on the badge `TextView` itself (instead of overwriting `card.contentDescription` which hides tile subtitle).
31. **[ManageFavoritesActivity.kt:180-191]** Clear child `view.background = null` and set `view.isDuplicateParentStateEnabled = true` on TV Spinner closed-state `getView()`.
32. **[StorageBrowserActivity.kt, CustomTileActivity.kt, ManageFavoritesActivity.kt]** Track and cancel `badgeRefreshJob` before launching a new `onResume()` scan.

### 🔵 Suggestions
33. **[BookmarkWidgetFactory.kt:79-83]** Cache `FavoriteBadgeManager.getAllUnseenCounts(context)` once in `loadData()` instead of per-row JSON parsing in `getViewAt()`.
34. **[FavoriteIconComposer.kt:177-182]** Drop redundant `isFakeBoldText = true` when `Typeface.DEFAULT_BOLD` is already set.
35. **[FavoriteBadgeDiffEngine.kt:50-73]** Cap `currentFileNames` with the same `capSnapshot()` boundary in `computeDiff()` so >5,000-file folders don't repeatedly re-report tail files as unseen.
36. **[FavoritesManager.kt:240-243]** Trigger `FavoriteBadgeWorker.syncSchedule(context)` inside `setBadgePollIntervalMinutes` as a safety net.
37. **[FavoriteDialogHelper.kt:337-342]** Set `ViewCompat.setStateDescription` on badge toggle cards for TalkBack clarity.
38. **[CustomTileActivity.kt]** Add TV "Mark as seen" option parity for badged favorite tiles inside Custom Tiles (if TV edit options menu exists).

## Checklist Coverage
- Kotlin Correctness: Findings #1, #2, #3, #8, #22, #26
- Coroutines & Thread Safety: Findings #5, #6, #11, #24, #28, #32
- XML Views, Layouts & UFMStandard: Findings #14, #15, #21, #29, #30, #31, #37
- Android Lifecycle & Architecture: Findings #13, #16, #17, #18, #19
- Security & Backup Hygiene: Findings #4, #7, #9, #10, #27
- Performance: Findings #13, #17, #19, #33

## Verdict
Needs fixes — applying all 38 findings (Critical, Major, Minor, and Suggestions) immediately before Polish & Testing.
