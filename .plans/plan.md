# Implementation Plan: Notification Badges for Favorite Folders (Issue #107)

## Goals
Deliver opt-in new-file notification badges for **local and SAF favorite folders** across Mobile and Android TV (all store flavours: Google, Amazon, FOSS; all browser modes: Standalone, Tabbed, Twin Window; available to Free and Pro users), satisfying every requirement in `.plans/spec.md` and `.plans/clarifications.md`:
- Per-favorite-folder opt-in **Notify on new files** toggle (OFF by default) and secondary **Background monitoring & notification** toggle (OFF by default), plus a user-selectable background check interval (`15 min` / `30 min` / `1 hour`, default `15 min`).
- Accurate direct-child new-file detection using a **snapshot of seen file names/IDs** (detecting copied files with old timestamps and automatically decrementing/clearing if unseen files are deleted).
- High-contrast numeric count badges (`1`–`99`, `99+`) on **UFM Main Menu favorite tiles**, **Custom Tiles** (both aggregated on parent Custom Tile and individual inner tiles), **Android Home Screen Favorites widget**, and **Mobile pinned Home Screen shortcuts** (redrawn via `ShortcutManagerCompat.updateShortcuts()`), plus TV preview channel poster updates where pinned.
- Automatic clearing across all surfaces when opening the folder from any entry point (Main Menu, Custom Tile, widget, pinned shortcut, notification, or Standalone/Tabbed/Twin Window browser), plus a manual **Mark as seen** action.
- Grouped per-folder Android status-bar notifications (with Android 13+ `POST_NOTIFICATIONS` permission handling) and **zero idle background work** when no folder has background monitoring enabled.
- Full UFMStandard, Colorblind Palette, Android TV Focused/Selected/Unfocused readability, TalkBack accessibility, localization, and Settings Backup & Restore compliance.

---

## Architecture Overview

```mermaid
flowchart TD
    subgraph UI["User Configuration & Display Surfaces"]
        FavDialog["FavoriteDialogHelper\n(Add / Edit Favorite)"]
        ManageFav["ManageFavoritesActivity\n+ Interval Selector"]
        MainMenu["StorageBrowserActivity\n+ StorageAdapter"]
        CustomTile["CustomTileActivity\n+ Aggregated Parent Badge"]
        Widget["BookmarkWidgetProvider\n+ BookmarkWidgetFactory"]
        Shortcuts["FavoriteHomeScreenManager\n+ FavoriteIconComposer"]
    end

    subgraph Core["Favorite Badge Engine"]
        DiffEngine["FavoriteBadgeDiffEngine\n(Pure Kotlin / Plain JUnit)"]
        BadgeMgr["FavoriteBadgeManager\n(Scan, Baseline, Clear, Sync)"]
        StatePrefs["ufm_favorite_badge_state\n(Device-Local SharedPrefs)"]
        FavMgr["FavoritesManager\n(ufm_favorites_prefs — Backed Up)"]
    end

    subgraph Background["Background Monitoring & Clearing"]
        Worker["FavoriteBadgeWorker\n(WorkManager Periodic 15/30/60m)"]
        Notifier["FavoriteBadgeNotifier\n(Grouped Per-Folder Notifications)"]
        Boot["BootReceiver + UfmApplication"]
        BrowserHooks["FileBrowserActivity & FileBrowserFragment\n(loadDirectory / onPause)"]
    end

    FavDialog --> FavMgr
    FavDialog --> BadgeMgr
    ManageFav --> FavMgr
    ManageFav --> BadgeMgr
    ManageFav --> Worker
    BadgeMgr --> DiffEngine
    BadgeMgr --> StatePrefs
    BadgeMgr --> FavMgr
    BadgeMgr --> Widget
    BadgeMgr --> Shortcuts
    BadgeMgr --> Notifier
    MainMenu --> BadgeMgr
    CustomTile --> BadgeMgr
    Worker --> BadgeMgr
    Boot --> Worker
    BrowserHooks --> BadgeMgr
```

### Key Architectural Decisions
1. **Separation of Backed-Up Preferences vs. Device-Local Snapshot State:**
   - User-configured monitoring preferences (`monitorNewFiles`, `backgroundNotify` on `FavoriteItem`, plus `favorite_badge_poll_interval_minutes` in `ufm_favorites_prefs`) live in `ufm_favorites_prefs`, which is **already registered** in `SettingsBackupManager.kt` (`L295`, `L752`). All values are primitive/JSON-string types (no `StringSet`), preserving 100% backward compatibility with older backups.
   - Transient device-local state (seen direct-child file name snapshots, current unseen counts, last-notified counts, and SAF-revoked flags) lives in a separate non-backed-up `SharedPreferences("ufm_favorite_badge_state", MODE_PRIVATE)`. After a cross-device restore, `SettingsBackupManager.performRestore()` clears stale local badge state and reschedules `FavoriteBadgeWorker`, so the first scan establishes a clean baseline on the target device.
2. **Pure-Kotlin Diff & Filter Engine (`FavoriteBadgeDiffEngine`):**
   - Zero `android.*` imports (no `android.util.Log`), enabling fast plain-JUnit 4 unit tests without Robolectric (matching `isReturnDefaultValues = false` in `app/build.gradle.kts`).
   - Compares current direct-child file names against the stored `seenNames` set: `unseenNames = currentFiles - seenNames`. On first scan (`seenNames == null`), establishes baseline (`unseenCount = 0`). Automatically handles deleted unseen files (FR-09) and copied files with old timestamps.
3. **Unified Local + SAF Directory Listing:**
   - Local folders use `File.listFiles()` (direct child files only, skipping directories).
   - SAF folders (`SafTreeManager.isSaf(context, path)`) query `DocumentsContract.buildChildDocumentsUriUsingTree(...)` with `COLUMN_DISPLAY_NAME` and `COLUMN_MIME_TYPE` (skipping `MIME_TYPE_DIR`), reusing `SafTreeManager`'s tree/docId resolution. Revoked SAF grants are caught cleanly and recorded as a non-crashing `safPermissionRevoked` flag.
   - Respects `HiddenFilesManager.isShowHiddenFilesEnabled` + `HiddenFilesManager.isJunkOrHidden(name)` and skips transient temp files (`.tmp`, `.part`, `.crdownload`, `.download`, `.pending-*`).
4. **Zero Idle Background Overhead (NFR-01):**
   - `FavoriteBadgeWorker.syncSchedule(context)` enqueues a unique periodic `CoroutineWorker` (`"favorite_folder_badge_monitor"`) with `Constraints.Builder().setRequiresBatteryNotLow(true)` **only** when at least one favorite has `monitorNewFiles && backgroundNotify`. Otherwise it cancels the unique work immediately.
5. **Single Clearing Funnel Across All Browser Modes:**
   - Both `FileBrowserActivity.loadDirectory(...)` (Standalone, `L5726`) and `FileBrowserFragment.loadDirectory(...)` (Tabbed & Twin Window, `L3222`) call `FavoriteBadgeManager.markFolderSeenByPath(appContext, pathStr)` asynchronously on `Dispatchers.IO`. Opening a folder from Main Menu, Custom Tile, widget, pinned shortcut, or notification all land in `loadDirectory(...)`, guaranteeing consistent clearing everywhere.
   - Additionally, `onPause()` in `FileBrowserActivity` / `FileBrowserFragment` re-baselines the currently open folder if it is a monitored favorite, preventing a stale badge when a file arrives while the user is already viewing that folder.
6. **Zero Resource Flavour Overrides Needed:**
   - Research confirmed `app/src/foss/res/`, `app/src/google/res/`, `app/src/tv/res/`, and `app/src/amazon/` contain **zero** overrides for storage tile, favorite, widget, or custom tile layouts/strings. All resource changes live in `app/src/main/res/`.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeDiffEngine.kt` — Pure-Kotlin badge diffing, formatting, and path matching
- **What:** Stateless, Android-free logic for computing unseen file counts from direct-child snapshots, filtering hidden/temp files, formatting badge text (`1`–`99`, `99+`), aggregating Custom Tile child counts, checking favorite eligibility, and normalizing folder paths.
- **Key details:**
  - `data class BadgeDiffResult(val updatedSeenNames: Set<String>, val unseenNames: Set<String>, val unseenCount: Int)`
  - `fun computeDiff(seenNames: Set<String>?, currentFileNames: Set<String>): BadgeDiffResult`
  - `fun formatBadgeCount(count: Int): String?` (`null` for `<= 0`, `"99+"` for `> 99`, else `count.toString()`)
  - `fun isEligible(isFolder: Boolean, isNetwork: Boolean, isStorageTileFavorite: Boolean): Boolean`
  - `fun isTempFileName(name: String): Boolean`
  - `fun aggregateCounts(childIds: Collection<String>, countsByFavoriteId: Map<String, Int>): Int`
  - `fun normalizePath(path: String): String`
  - `const val MAX_SNAPSHOT_ENTRIES = 5000` (memory safety guard for massive folders)

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeManager.kt` — Central coordinator for scanning, state persistence, clearing, and surface sync
- **What:** Manages `"ufm_favorite_badge_state"` SharedPreferences, scans local & SAF monitored folders off the main thread, baselines folders on enable/open/mark-as-seen, and pushes updates to widget, pinned shortcuts, TV posters, and notifications.
- **Key details:**
  - `fun getUnseenCount(context: Context, favoriteId: String): Int`
  - `fun getAllUnseenCounts(context: Context): Map<String, Int>`
  - `fun isSafPermissionRevoked(context: Context, favoriteId: String): Boolean`
  - `fun establishBaselineAsync(context: Context, favorite: FavoritesManager.FavoriteItem)` — snapshots current direct-child files when user enables monitoring (FR-04).
  - `fun refreshAllMonitoredFolders(context: Context, postNotifications: Boolean = false): Map<String, Int>` — scans all eligible monitored favorites; updates counts, widget, pinned shortcuts, and (when `postNotifications == true`) triggers `FavoriteBadgeNotifier`.
  - `fun markFavoriteSeen(context: Context, favoriteId: String)` — manual **Mark as seen** (FR-15) and single-favorite clear; updates snapshot to current files, sets unseen count to `0`, cancels notification, refreshes widget & pinned shortcut.
  - `fun markFolderSeenByPath(context: Context, folderPath: String)` — normalizes path, matches all monitored favorites pointing to that folder (handles duplicates), baselines and clears them all (FR-14).
  - `fun onFavoriteDisabledOrRemoved(context: Context, favoriteId: String)` — removes stored snapshot/count, cancels notification, restores clean pinned shortcut icon, and calls `FavoriteBadgeWorker.syncSchedule(context)`.
  - `fun clearAllState(context: Context)` — used on `clearAllFavorites` and post-restore reset.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeWorker.kt` — Periodic WorkManager background scanner
- **What:** `CoroutineWorker` that runs `FavoriteBadgeManager.refreshAllMonitoredFolders(applicationContext, postNotifications = true)` when background monitoring is enabled for at least one favorite folder.
- **Key details:**
  - `const val WORK_NAME = "favorite_folder_badge_monitor"`
  - `fun syncSchedule(context: Context)`: checks if any favorite has `monitorNewFiles && backgroundNotify`; if yes, reads `FavoritesManager.getBadgePollIntervalMinutes(context)` (`15`, `30`, or `60`), builds `PeriodicWorkRequestBuilder<FavoriteBadgeWorker>(interval.coerceAtLeast(15), TimeUnit.MINUTES)` with `Constraints.Builder().setRequiresBatteryNotLow(true)`, and calls `enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)`. If none, calls `cancelUniqueWork(WORK_NAME)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeNotifier.kt` — Grouped per-folder Android status-bar notifications
- **What:** Creates the `"favorite_folder_badges"` notification channel (`IMPORTANCE_DEFAULT`, `setShowBadge(true)`), checks `POST_NOTIFICATIONS` on Android 13+, posts individual per-folder notifications grouped under a UFM summary notification, and cancels notifications when cleared.
- **Key details:**
  - `const val CHANNEL_ID = "favorite_folder_badges"`
  - `const val GROUP_KEY = "ufm_favorite_folder_badges_group"`
  - `fun notifyNewFiles(context: Context, favorite: FavoritesManager.FavoriteItem, unseenCount: Int)` — tapping opens `FileBrowserActivity` directly to `favorite.path` (with `EXTRA_INITIAL_PATH`, `EXTRA_STORAGE_LABEL`, `EXTRA_FROM_FAVORITE_SHORTCUT = true`). Only re-alerts when `unseenCount` increases above `lastNotifiedCount` (prevents burst spam).
  - `fun cancelNotification(context: Context, favoriteId: String)` — cancels the folder's notification and cancels the summary notification if no active child notifications remain.
  - `fun cancelAll(context: Context)`
  - `fun canPostNotifications(context: Context): Boolean`

### `app/src/main/res/drawable/bg_fav_badge_pill.xml` — High-contrast rounded badge pill drawable
- **What:** Rounded pill (`corners radius="10dp"`) with solid high-contrast fill and subtle 1dp border stroke, tinted dynamically at runtime via `ColorblindPalette` / theme tokens for Light, Dark, AMOLED, and Colorblind modes.

### Unit Tests to Create
- `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeDiffEngineTest.kt` (plain JUnit 4)
- `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeManagerTest.kt` (Robolectric + JUnit 4)

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoritesManager.kt`
- **What:** Extend `FavoriteItem`, add background poll interval preference, expose `notifyWidget`, and hook cleanup on remove/clear.
- **Key details:**
  - Add `val monitorNewFiles: Boolean = false` and `val backgroundNotify: Boolean = false` to `FavoriteItem` (`L26–38`).
  - Update `toJson()` (`L60–74`) and `fromJson()` (`L87–111`, using `optBoolean(..., false)` for backward compatibility).
  - Update `addFavorite()` (`L135–155`) merge logic to preserve/merge `monitorNewFiles` and `backgroundNotify`.
  - Add `getBadgePollIntervalMinutes(context): Int` (default `15`, valid values `15`, `30`, `60`) and `setBadgePollIntervalMinutes(context, minutes: Int)` stored in `ufm_favorites_prefs` under `"favorite_badge_poll_interval_minutes"`.
  - Change `private fun notifyWidget(context)` (`L217`) to `fun notifyWidget(context)` so `FavoriteBadgeManager` can trigger widget refreshes.
  - In `removeFavorite()` (`L167–183`) and `clearAllFavorites()` (`L185–197`), call `FavoriteBadgeManager.onFavoriteDisabledOrRemoved(context, item.id)` / `FavoriteBadgeManager.clearAllState(context)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteDialogHelper.kt` & Layouts
- **Layouts:** `dialog_add_favorite.xml`, `dialog_add_favorite_tv.xml`, `dialog_favorite_destination.xml`, `dialog_favorite_destination_tv.xml`
- **What:** Add per-favorite opt-in badge monitoring toggles to both Add Favorite and Edit/Destination dialogs, plus a **Mark as seen** action and SAF-permission warning in the Edit dialog.
- **Key details:**
  - When `FavoriteBadgeDiffEngine.isEligible(isFolder, isNetwork, isStorageTileFavorite)` is true:
    - Show glass toggle card **Notify on new files** (OFF by default).
    - When enabled, reveal secondary glass toggle card **Background monitoring & notification** (OFF by default).
    - Provide an optional `onRequestNotificationPermission: (() -> Unit)? = null` callback so `ManageFavoritesActivity` (or calling Activity) can request `POST_NOTIFICATIONS` on Android 13+ when enabling background notifications; if denied, keep `monitorNewFiles = true` and show a non-blocking toast explaining in-app badges still work.
  - In `showDestinationPickerDialog(...)` (`L118–178`):
    - Pre-populate `monitorNewFiles` and `backgroundNotify` from the existing `FavoriteItem`.
    - If `FavoriteBadgeManager.getUnseenCount(context, favorite.id) > 0`, show a **Mark as seen** button that calls `FavoriteBadgeManager.markFavoriteSeen(context, favorite.id)` and refreshes UI.
    - If `FavoriteBadgeManager.isSafPermissionRevoked(context, favorite.id)`, show a subtle inline warning text.
    - On Save: if `monitorNewFiles` toggled ON, call `FavoriteBadgeManager.establishBaselineAsync(context, updated)`; if toggled OFF, call `FavoriteBadgeManager.onFavoriteDisabledOrRemoved(context, updated.id)`. Always call `FavoriteBadgeWorker.syncSchedule(context)` if `backgroundNotify` changed.
  - TV layouts (`*_tv.xml`) strictly follow UFMStandard: yellow focus fill + dark text when focused, accent surface + 2dp accent border + white text when checked/unfocused, frosted glass + white text when unchecked/unfocused, respecting `ColorblindPalette`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ManageFavoritesActivity.kt`, `ManageFavoritesAdapter.kt` & Layouts
- **Layouts:** `activity_manage_favorites.xml`, `activity_manage_favorites_tv.xml`, `item_manage_favorite.xml`, `item_manage_favorite_tv.xml`
- **What:** Display badge counts and monitoring indicators on favorite rows, add the **Background check interval** (`15 min` / `30 min` / `1 hour`) selector, and wire `POST_NOTIFICATIONS` permission launcher.
- **Key details:**
  - Register `ActivityResultContracts.RequestPermission()` for `Manifest.permission.POST_NOTIFICATIONS` on API 33+.
  - Add a compact **Background check interval** bar (visible when at least one favorite has `backgroundNotify == true`) using UFMStandard custom Spinner (`bg_reindex_option_card` + `item_dropdown_popup` on Mobile; `selector_tv_button_yellow` + `item_tv_spinner_dropdown` on TV). Changing interval persists via `FavoritesManager.setBadgePollIntervalMinutes()` and calls `FavoriteBadgeWorker.syncSchedule(this)`.
  - In `ManageFavoritesAdapter`: bind `@+id/txtFavBadgeCount` (showing formatted count when `> 0`) and a subtle monitoring indicator chip/subtitle when `monitorNewFiles == true`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageItem.kt`
- **What:** Add `val badgeCount: Int = 0` to `StorageItem` (`L18–86`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`
- **What:** Populate `badgeCount` on favorite tiles and aggregated `badgeCount` on parent Custom Tiles, trigger async foreground scan on `onResume()`, and expose **Mark as seen** in TV Edit Options and Mobile Edit Mode.
- **Key details:**
  - In `buildAllKnownTiles(context)` (`L570–621`) and `loadStorageVolumes()` (`L5893–5947`): set `badgeCount = FavoriteBadgeManager.getUnseenCount(context, fav.id)` for favorite tiles.
  - In `removeCustomTileChildrenAndAddContainers()` (`L5413–5442`): compute `badgeCount = FavoriteBadgeDiffEngine.aggregateCounts(childIds, countsByFavoriteId)` on each Custom Tile container `StorageItem`.
  - In `onResume()` (`L1581–1630`): launch a `lifecycleScope.launch(Dispatchers.IO)` scan calling `FavoriteBadgeManager.refreshAllMonitoredFolders(applicationContext, postNotifications = false)`. If any counts changed compared to displayed counts, reload/update adapter on Main thread without blocking UI (NFR-02).
  - In `showTvEditOptionsMenu(item)` (`L4980–5042`): when `item.isFavoriteTile && item.badgeCount > 0`, add **"Mark as seen"** option that calls `FavoriteBadgeManager.markFavoriteSeen(...)` and refreshes tiles.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/CustomTileActivity.kt`
- **What:** Refresh monitored favorite counts on `onResume()` so inner favorite tiles always display up-to-date badges when returning from a folder.
- **Key details:**
  - `loadTiles()` (`L306–348`) already delegates to `StorageBrowserActivity.buildAllKnownTiles(this)`, which populates `badgeCount`. Add a non-blocking `lifecycleScope.launch(Dispatchers.IO)` refresh on `onResume()` (`L187–191`) to re-scan monitored favorites inside this Custom Tile and update the list if changed.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAdapter.kt` & 5 Tile Layouts
- **Layouts:** `item_storage_card.xml`, `item_storage_card_tv.xml`, `item_storage_grid.xml`, `item_storage_grid_tv.xml`, `item_storage_nested_card.xml`
- **What:** Add `@+id/txtFavBadgeCount` (`TextView`, `bg_fav_badge_pill`, `visibility="gone"`) to all 5 tile layouts and bind it in both `StorageViewHolder.bind()` and `CategoryGroupViewHolder.createChildTileView()`.
- **Key details:**
  - Keep `txtFavBadgeCount` separate from `txtNewBadge` (which is reserved for `isNewlyMounted` storage volumes).
  - Format with `FavoriteBadgeDiffEngine.formatBadgeCount(item.badgeCount)`.
  - Apply high-contrast pill tint via `ColorblindPalette` (`statusError(context)` / `focusAccent(context)` with high-contrast text color) so it remains legible across Light, Dark, AMOLED, Colorblind, and TV focused/unfocused states.
  - Set TalkBack `contentDescription` on the tile/badge using `R.plurals.fav_badge_new_files_cd` (e.g., `"Voicemail, 3 new files"`).
  - Update `TileAppearanceHelper.applyListReflow` trailing-view check (`StorageAdapter.kt:1764–1778`) to include `txtFavBadgeCount?.visibility == View.VISIBLE`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/widget/BookmarkWidgetFactory.kt` & `widget_item_bookmark.xml`
- **What:** Render the numeric badge pill on monitored favorite folder rows in the Android Home Screen Favorites widget.
- **Key details:**
  - Add `@+id/widget_item_badge` (`TextView`, `bg_fav_badge_pill`, `visibility="gone"`) between `widget_item_label` and `widget_item_chevron` in `widget_item_bookmark.xml`.
  - In `BookmarkWidgetFactory.getViewAt()` (`L66–108`), read `FavoriteBadgeManager.getUnseenCount(context, fav.id)`, format via `FavoriteBadgeDiffEngine.formatBadgeCount(count)`, and toggle `View.VISIBLE` / `View.GONE` + text + contentDescription.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteIconComposer.kt`, `FavoriteHomeScreenManager.kt` & `FavoritePosterRenderer.kt`
- **What:** Draw numeric badge overlay on Mobile pinned shortcut bitmaps and update pinned shortcuts dynamically via `ShortcutManagerCompat.updateShortcuts()`.
- **Key details:**
  - `FavoriteIconComposer.createShortcutIcon(context, item, badgeCount: Int = 0)` and `composeIconBitmap(context, item, badgeCount: Int = 0)`: when `badgeCount > 0`, draw a crisp high-contrast numeric pill/circle badge (`1`–`99`, `99+`) at top-right (`[112, 6, 186, 66]`) with a 4px contrast border ring (replacing the gold star badge while unread; restoring the gold star when `badgeCount == 0`).
  - `FavoriteHomeScreenManager.updatePinnedShortcutBadge(context, item, badgeCount: Int)`: if `item.isPinnedMobile`, build updated `ShortcutInfoCompat` with the badged icon and call `ShortcutManagerCompat.updateShortcuts(context, listOf(shortcut))` inside `try/catch` (graceful degradation on restrictive launchers).
  - `FavoritePosterRenderer.renderPoster(context, item, badgeCount: Int = 0)` + `TvPreviewManager`: optional badge pill overlay on TV preview poster when `item.isPinnedTv`, re-rendering cached PNG when badge count changes.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` & `FileBrowserFragment.kt`
- **What:** Clear unseen badges automatically whenever a monitored favorite folder is opened or exited in Standalone, Tabbed, or Twin Window modes.
- **Key details:**
  - `FileBrowserActivity.loadDirectory()` (`L5726`, inside `if (!isCategoryMode)`): call `FavoriteBadgeManager.markFolderSeenByPathAsync(applicationContext, pathStr)`.
  - `FileBrowserActivity.onPause()`: if `!isCategoryMode`, re-baseline `currentDir` if it is a monitored favorite (handles files arriving while the folder is open).
  - `FileBrowserFragment.loadDirectory()` (`L3222`): call `FavoriteBadgeManager.markFolderSeenByPathAsync(appContext, pathStr)`.
  - `FileBrowserFragment.onPause()`: re-baseline `currentDir` if it is a monitored favorite.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/receiver/BootReceiver.kt`, `UfmApplication.kt` & `SettingsBackupManager.kt`
- **What:** Reschedule background monitoring on boot, app startup, and settings restore.
- **Key details:**
  - `BootReceiver.kt` (`L36–44`): add `try { FavoriteBadgeWorker.syncSchedule(appCtx) } catch (_: Exception) {}` inside the existing `boot-receiver-init` thread.
  - `UfmApplication.kt` (`L696–718`): add `try { FavoriteBadgeWorker.syncSchedule(this) } catch (_: Exception) {}` inside the existing `ufm-startup-io` thread.
  - `SettingsBackupManager.kt` (`performRestore`, `L958–965`): when `ufm_favorites_prefs` is restored, call `FavoriteBadgeManager.clearAllState(context)` and `FavoriteBadgeWorker.syncSchedule(context)`.

### `app/src/main/res/values/strings.xml`
- **What:** Add all new translatable strings and `<plurals>` (`fav_badge_notify_title`, `fav_badge_notify_subtitle`, `fav_badge_bg_title`, `fav_badge_bg_subtitle`, `fav_badge_interval_label`, `fav_badge_interval_15m`, `fav_badge_interval_30m`, `fav_badge_interval_60m`, `fav_badge_mark_seen`, `fav_badge_marked_seen_toast`, `fav_badge_notif_channel_name`, `fav_badge_notif_channel_desc`, `fav_badge_notif_summary_title`, `fav_badge_notif_permission_denied`, `fav_badge_saf_revoked_hint`, `plurals/fav_badge_new_files_cd`, `plurals/fav_badge_notif_body`).
- **Final task:** Run `python -u translate_strings.py verify` after adding new English strings (no existing English strings modified).

---

## Data Model

### `FavoritesManager.FavoriteItem` (Persisted in `ufm_favorites_prefs` — Backed Up)
```kotlin
data class FavoriteItem(
    val id: String,
    val path: String,
    val label: String,
    val isFolder: Boolean,
    val isNetwork: Boolean,
    val shareId: String? = null,
    val isPinnedMobile: Boolean = false,
    val isPinnedTv: Boolean = false,
    val tvProgramUri: String? = null,
    val isStorageTileFavorite: Boolean = false,
    val showOnMainMenu: Boolean = false,
    val monitorNewFiles: Boolean = false,   // NEW: opt-in badge monitoring
    val backgroundNotify: Boolean = false   // NEW: opt-in background scan + notification
)
```
- Plus key `"favorite_badge_poll_interval_minutes"` (`Int`, default `15`, values `15 | 30 | 60`) in `ufm_favorites_prefs`.

### Device-Local Badge State (`ufm_favorite_badge_state` — NOT Backed Up)
Stored per `favoriteId` as a compact JSON object under key `"state_<favoriteId>"`:
```json
{
  "seen": ["voicemail_001.m4a", "voicemail_002.m4a"],
  "unseenCount": 2,
  "lastNotifiedCount": 2,
  "safRevoked": false,
  "updatedAt": 1766690000000
}
```

---

## Dependencies
- **Zero new third-party dependencies.** Reuses libraries already present in `app/build.gradle.kts`:
  - `androidx.work:work-runtime-ktx:2.10.1`
  - `androidx.core:core-ktx:1.10.1` (`ShortcutManagerCompat`, `NotificationCompat`)
  - `androidx.documentfile:documentfile:1.0.1` / `DocumentsContract` (`SafTreeManager`)
  - `kotlinx-coroutines-android:1.7.3`
  - `junit:junit:4.13.2` & `org.robolectric:robolectric:4.12.1` (for unit tests)
- No ProGuard/R8 rule additions required (zero new libraries, no reflection-only models).

---

## Test Plan

### Automated Unit Tests
1. **`FavoriteBadgeDiffEngineTest` (Plain JUnit 4):**
   - Baseline creation on first scan (`seenNames == null` → `unseenCount == 0`).
   - Adding 1, 5, and 120 new files → `unseenCount` = `1`, `5`, `120`; `formatBadgeCount` = `"1"`, `"5"`, `"99+"`.
   - Deleting an unseen file before opening → `unseenCount` decrements/clears to `0`.
   - Copying a file with an old mtime → still detected as unseen because snapshot compares names.
   - Temp file filtering (`.tmp`, `.part`, `.crdownload`, `.pending-*`).
   - Eligibility checks (local folder = true, SAF folder = true, file = false, network folder = false, storage tile = false).
   - Custom Tile aggregation (`aggregateCounts`) including `> 99` formatting.
   - Path normalization matching (trailing slashes, duplicate favorites).
2. **`FavoriteBadgeManagerTest` (Robolectric + JUnit 4):**
   - `FavoriteItem` JSON round-trip with new fields and backward-compatible deserialization of legacy JSON without `monitorNewFiles`/`backgroundNotify`.
   - Local temp directory scan: baseline → create 2 files → scan returns `2` → delete 1 file → scan returns `1` → `markFolderSeenByPath` clears to `0`.
   - Duplicate favorites pointing to same directory both clear on `markFolderSeenByPath`.
   - `onFavoriteDisabledOrRemoved` wipes stored state.
   - Poll interval persistence (`15`, `30`, `60`) with invalid-value coercion to `15`.

### Build & Device Verification
- `./gradlew testMobileGoogleDebugUnitTest` — all unit tests pass.
- `./gradlew assembleMobileGoogleDebug` & `./gradlew assembleTvGoogleDebug` — both Mobile and TV debug APKs compile cleanly.
- Manual on-device verification on Mobile & Android TV covering every checkbox in `.plans/spec.md` Success Criteria.

---

## Risks & Mitigations
- **Risk: Third-party launchers ignore `ShortcutManagerCompat.updateShortcuts()` or fail silently.**
  → *Mitigation:* Wrap shortcut updates in `try/catch`, degrade gracefully without errors, and keep in-app Main Menu badges, Custom Tile badges, and the Favorites widget authoritative.
- **Risk: Very large monitored folder (10,000+ files) bloats SharedPreferences JSON or slows Main Menu resume.**
  → *Mitigation:* Always scan off the main thread (`Dispatchers.IO`), cap stored snapshot entries at `MAX_SNAPSHOT_ENTRIES = 5000` (sorted/recent), and only persist when snapshot or count actually changes.
- **Risk: SAF folder loses persisted URI permission after reboot/unmount.**
  → *Mitigation:* Catch `SecurityException` / null cursor in SAF scan, mark `safRevoked = true` without crashing, clear stale badge, and display a gentle hint when editing the favorite.
- **Risk: Burst file writes trigger rapid repeated notifications or widget redraws.**
  → *Mitigation:* Only notify when `unseenCount > lastNotifiedCount` and coalesce widget/shortcut updates to once per scan pass.
- **Risk: Cross-device Settings Backup restores stale local file snapshots.**
  → *Mitigation:* Keep snapshots in a separate non-backed-up prefs file (`ufm_favorite_badge_state`) and clear it in `SettingsBackupManager.performRestore()`, while keeping user toggles and interval in `ufm_favorites_prefs`.
