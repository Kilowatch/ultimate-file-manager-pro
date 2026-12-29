# Implementation Plan: Fix Favorite Folder Notification Badge Display, Pinned Shortcut Sync & Background Setup Diagnostics (Issue #109)

## Goals
Resolve all root causes behind GitHub Issue #109 so that monitored local and SAF favorite folders reliably detect new files, display accurate numeric badges (`1`–`99`, `99+`) on **every** UFM Main Menu layout (including **Custom Canvas**), synchronize pinned Android home screen shortcuts without breaking on restrictive OEM launchers (such as **Xiaomi MIUI 14 / Android 13**), and give users immediate **"Check now"**, **"Refresh Shortcut"**, and **Badge & Background Setup / Diagnostics** tools across Mobile and Android TV (Google Play, Amazon, FOSS — zero new dependencies).

Success criteria mapped from `.plans/spec.md`:
- Badges render & refresh live across Modern Categorized, Custom Canvas (`MAIN_MENU_TILE` + `PINNED_FOLDER` + Custom Tile containers), Classic List, Classic Grid, Custom Tiles, and Manage Favorites.
- Pinned shortcut reconciliation never wipes `isPinnedMobile` on MIUI/OEM launchers returning an empty pinned list; re-adding a favorite never mismatches the shortcut UUID; unpinning never clobbers monitoring flags; shortcut badge stays inside the launcher icon safe zone.
- Immediate **Check now** scan in Manage Favorites, **Refresh Shortcut** fallback in Favorite Edit, and live **Badge & Background Setup / Diagnostics** dialog (Mobile + Android TV 3-state D-pad compliant) with safe OEM/system settings shortcuts.
- All new/modified strings verified via `python -u translate_strings.py verify`, unit tests pass, and Mobile & TV builds succeed cleanly.

---

## Architecture Overview

```mermaid
flowchart TD
    UI[StorageBrowserActivity / CustomCanvas / CustomTileActivity / ManageFavoritesActivity]
    Worker[FavoriteBadgeWorker - Periodic 15/30/60m]
    Diag[FavoriteBadgeDiagnosticsDialog + Helper]
    Mgr[FavoriteBadgeManager + Live Listeners + LastScanAt]
    Diff[FavoriteBadgeDiffEngine - Pure Kotlin]
    Notif[FavoriteBadgeNotifier - Channel Pre-Create + Full Status]
    Home[FavoriteHomeScreenManager + FavoriteIconComposer]
    Widget[BookmarkWidgetFactory]

    UI -->|onResume / Check Now / Mark Seen| Mgr
    Worker -->|doWork - no battery-not-low block| Mgr
    Mgr --> Diff
    Mgr -->|notifyListeners on Main| UI
    Mgr -->|returns Boolean posted| Notif
    Mgr -->|safe MIUI reconcile + updateShortcuts| Home
    Mgr -->|notifyWidget| Widget
    Diag -->|reads live state & folder readability| Mgr
    Diag -->|reads permission & channel status| Notif
    Diag -->|safe system/OEM intents| UI
```

### Key Architectural Decisions
1. **Pure-Kotlin Diagnostics Logic (`FavoriteBadgeDiagnosticsHelper.kt`):** Keep OEM detection (`isXiaomiOrMiui(manufacturer, brand, miuiVersionProp)`), status evaluation (`ReadinessStatus`: `READY`, `ACTION_NEEDED`, `INFO`), and timestamp formatting free of `android.util.Log` so they run directly under plain JUnit 4 tests alongside `FavoriteBadgeDiffEngineTest`.
2. **Non-Destructive Mobile Shortcut Reconciliation:** In `FavoriteHomeScreenManager.reconcileMobile()`, when `ShortcutManagerCompat.getShortcuts(context, FLAG_MATCH_PINNED)` returns an **empty** list on an OEM launcher (MIUI 14 / HyperOS), do **not** clear `isPinnedMobile = false` for already-pinned favorites. Only flip `isPinnedMobile = false` when the launcher actually reports a non-empty pinned set (proving the API is functional on this launcher) OR when the user explicitly disables/unpins the shortcut. Also allow `updatePinnedShortcutBadges()` to attempt updating any favorite that is marked `isPinnedMobile == true` OR appears in the launcher's pinned set, log `updateShortcuts()` return value and `isRateLimitingActive`, and return a structured `ShortcutRefreshResult` for **Refresh Shortcut**.
3. **Canonical `addFavorite()` Return Value & Fresh Item Re-Read:** Change `FavoritesManager.addFavorite()` to return the persisted/merged `FavoriteItem` (preserving `existing.id` on path collision) and synchronize `FavoritesManager` mutations with an internal lock. Update `FavoriteDialogHelper.showAddFavoriteDialog()` to pass `saved` (never the discarded-UUID `favorite`) to `pinOrSchedule()`, and update `FavoriteHomeScreenManager.pinShortcut()` / `disableShortcut()` to re-read the latest persisted `FavoriteItem` before mutating `isPinnedMobile` so monitoring flags are never clobbered.
4. **Adaptive Safe-Zone Shortcut Badge Positioning:** Move `FavoriteIconComposer.drawNumericBadge()` inward into the adaptive icon safe zone (with generous margin from the 192×192 edge) so circular/squircle MIUI 14 icon masks never clip the numeric pill.
5. **Custom Canvas Full Badge Support + Live Refresh:** Add `txtFavBadgeCount` to `item_canvas_card_shortcut.xml` and `item_canvas_card_folder.xml`, bind it in `CustomCanvasCardBinder` (both `MAIN_MENU_TILE` and `PINNED_FOLDER`, hiding during canvas edit mode), aggregate Custom Tile child badges in `CustomCanvasController.loadAllCanvasTiles()`, and call `customCanvasController?.refresh()` whenever `StorageBrowserActivity` reloads volumes or receives a live badge change notification.
6. **Live Badge Change Listener & Hardened Background Worker:** Add a lightweight thread-safe listener registry (`addBadgeChangeListener` / `removeBadgeChangeListener`) and persisted `lastScanAt` + per-folder `lastOutcome` in `FavoriteBadgeManager`. Remove `.setRequiresBatteryNotLow(true)` from `FavoriteBadgeWorker.syncSchedule()`, add a brief initial delay (`5` seconds) only when newly enqueued so it never races `establishBaselineAsync()`, pre-create `FavoriteBadgeNotifier.CHANNEL_ID` on app startup and when background monitoring is enabled, and check both `NotificationManagerCompat.areNotificationsEnabled()` and `channel.importance != IMPORTANCE_NONE`.

---

## Files to Create

### 1. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeDiagnosticsHelper.kt`
- **What:** Pure-Kotlin diagnostics evaluator and OEM detection helper (zero `android.util.Log` imports for plain-JUnit 4 compatibility).
- **Key details:**
  - `enum class ReadinessStatus { READY, ACTION_NEEDED, INFO }`
  - `data class DiagnosticsInput(...)` & `data class DiagnosticsReport(...)` evaluating:
    1. Monitored folders summary (`monitoredCount`, `backgroundCount`, `pollIntervalMinutes`, `lastScanAtMs`)
    2. Notifications (`canPost`, `notificationsEnabled`, `channelEnabled`, `isApi33Plus`)
    3. Battery optimization (`isIgnoringBatteryOptimizations`)
    4. Folder readability (`readableCount`, `unreadableLabels`, `safRevokedLabels`)
    5. Home screen presence (`pinnedCount`, `isTv`, `isMiuiOrXiaomi`, `isPinSupported`)
  - `fun isXiaomiOrMiui(manufacturer: String, brand: String, miuiVersion: String = ""): Boolean`
  - `fun evaluate(input: DiagnosticsInput): DiagnosticsReport`
  - `fun shouldPreservePinnedFlagOnEmptyReconcile(reportedPinnedIds: Set<String>, existingPinnedCount: Int): Boolean` (pure helper unit-tested directly and reused by `FavoriteHomeScreenManager.reconcileMobile`).

### 2. `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteBadgeDiagnosticsDialog.kt`
- **What:** UFMStandard glass dialog controller (Mobile + Android TV) displaying live Badge & Background Setup / Diagnostics, quick-open system/OEM setting actions, and MIUI/Xiaomi + Favorites Widget tips.
- **Key details:**
  - Inflates `R.layout.dialog_favorite_badge_diagnostics` (Mobile) or `R.layout.dialog_favorite_badge_diagnostics_tv` (TV), uses `MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)` + transparent window background + embedded buttons (never `.setPositiveButton()`).
  - Loads folder readability & live status off the main thread (`Dispatchers.IO`), updates status pills/icons on `Dispatchers.Main` with `ColorblindPalette` + high-contrast colors.
  - Safe intent launchers with `try/catch` + `resolveActivity` fallbacks to `Settings.ACTION_APPLICATION_DETAILS_SETTINGS`:
    - Notification channel settings (`Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS` on API 26+, fallback `ACTION_APP_NOTIFICATION_SETTINGS`) or runtime `POST_NOTIFICATIONS` callback.
    - Battery optimization settings (`Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` / App Info fallback).
    - Best-effort MIUI/Xiaomi Autostart (`com.miui.securitycenter` / `AutoStartManagementActivity`) & MIUI Power/Battery settings, falling back cleanly to App Info on non-MIUI devices or if blocked.
  - Adapts automatically for Android TV (hides mobile-only MIUI/pinned-shortcut tips, shows TV Preview Channel status, ensures initial D-pad focus and vertical scrollbar navigation).

### 3. `app/src/main/res/layout/dialog_favorite_badge_diagnostics.xml`
- **What:** Mobile `UFMStandard` glass dialog layout (`bg_dialog_glass`, compact frosted header, `NestedScrollView` with `scrollbars="vertical"`, `fadeScrollbars="true"`, `fillViewport="true"`, glass status cards with action buttons, OEM/MIUI tips card, and embedded "Check now" + "Close" buttons).

### 4. `app/src/main/res/layout/dialog_favorite_badge_diagnostics_tv.xml`
- **What:** Android TV `UFMStandard` glass dialog layout (`layout_width="650dp"`, `bg_dialog_glass`, `NestedScrollView` with `scrollbars="vertical"`, `fadeScrollbars="true"`, `fillViewport="true"`, 3-state D-pad focusable action rows using `selector_tv_button` / `selector_tv_button_yellow`, `app:backgroundTint="@null"`, `tv_button_text_selector`, crisp white unfocused text, yellow focus + dark text).

### 5. `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeDiagnosticsHelperTest.kt`
- **What:** Plain-JUnit 4 unit tests verifying `FavoriteBadgeDiagnosticsHelper` (Xiaomi/MIUI detection, readiness states for notifications/channel/battery/SAF-revoked/unreadable folders, TV vs Mobile mode, and non-destructive empty-reconcile policy).

---

## Files to Modify

### Track A — Main Menu & Custom Canvas Badge Rendering + Live Refresh
1. **`app/src/main/res/layout/item_canvas_card_shortcut.xml`**
   - Wrap the inner content `LinearLayout` (`containerShortcutContent`) inside a `FrameLayout` (keeping `MaterialCardView` as root) and add `TextView` `@+id/txtFavBadgeCount` anchored `top|end` (`margin="8dp"`, `minWidth="22dp"`, `height="22dp"`, `bg_favorite_badge_pill`, `visibility="gone"`).
2. **`app/src/main/res/layout/item_canvas_card_folder.xml`**
   - Add `TextView` `@+id/txtFavBadgeCount` inside the existing root `FrameLayout` (line 13) anchored `top|end` (`margin="8dp"`, `visibility="gone"`).
3. **`app/src/main/java/za/kilowatch/ultimatefilemanager/canvas/CustomCanvasCardBinder.kt`**
   - Add `var isEditMode: Boolean = false` (or parameter on `createAndBindCardView`) so badges hide cleanly during Canvas edit mode when resize/delete handles occupy corners.
   - In `bindShortcutCard()` (L820–976): bind `txtFavBadgeCount` from `tile.badgeCount` (covers both Favorite folder tiles and Custom Tile containers).
   - In `bindFolderCard()` (L334–472): resolve matching monitored favorite for `card.targetPath` / `card.targetUri` via `FavoriteBadgeDiffEngine.normalizePath` and bind `txtFavBadgeCount` from `FavoriteBadgeManager.getUnseenCount(context, fav.id)`.
   - Reuse a shared helper `bindCanvasFavoriteBadge(txtBadge, label, badgeCount)` matching `StorageAdapter.bindFavoriteBadge` (Colorblind-aware badge fill, white bold text, TalkBack plurals).
4. **`app/src/main/java/za/kilowatch/ultimatefilemanager/canvas/CustomCanvasView.kt`**
   - Pass `isEditMode` to `CustomCanvasCardBinder` before rendering cards (`L156`) so badges hide in edit mode and reappear on exit.
5. **`app/src/main/java/za/kilowatch/ultimatefilemanager/canvas/CustomCanvasController.kt`**
   - In `loadAllCanvasTiles()` (L250–269): fetch `FavoriteBadgeManager.getAllUnseenCounts(activity)` and set `badgeCount = FavoriteBadgeDiffEngine.aggregateCounts(CustomTileManager.getChildTiles(activity, ct.id), badgeCountsById)` on every `StorageItem(..., isCustomTile = true)`.
6. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`**
   - Refresh `customCanvasController?.refresh()` inside `loadStorageVolumes()` (when `MainMenuViewModeManager.loadViewMode(this) == ViewMode.CUSTOM_CANVAS`) AND inside `onResume()`'s `favoriteBadgeRefreshJob` when `afterCounts != beforeCounts`.
   - Register a lightweight `FavoriteBadgeManager` live listener in `onStart()` / unregister in `onStop()` so background worker scans or async `markFolderSeenByPathAsync()` completions immediately refresh both `storageAdapter` and `customCanvasController`.

### Track B — Pinned Shortcut Reconciliation, Icon Safe Zone & Dialog Fixes
7. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoritesManager.kt`**
   - Guard `addFavorite`, `updateItem`, `removeFavorite`, `clearAll` with a `favoritesLock` (`ReentrantLock`) to prevent concurrent read-modify-write races.
   - Change `addFavorite(context, favorite): FavoriteItem` to return the persisted/merged `FavoriteItem` (existing callers ignoring the return value remain source-compatible).
   - Add `updateItemsBatch(context, items)` so reconciliation writes once and calls `notifyWidget()` once instead of N times.
8. **`app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteHomeScreenManager.kt`**
   - Fix `reconcileMobile()` (L252–278): if `pinnedIds.isEmpty()` and any favorite already has `isPinnedMobile == true`, preserve existing `isPinnedMobile` flags (MIUI 14 / OEM launcher guard via `FavoriteBadgeDiagnosticsHelper.shouldPreservePinnedFlagOnEmptyReconcile`). Only write back when a genuine change occurred using `FavoritesManager.updateItemsBatch()`.
   - Fix `pinShortcut()` (L139–171) & `disableShortcut()` (L176–189): re-read the latest persisted `FavoriteItem` from `FavoritesManager` before flipping `isPinnedMobile` so monitoring/background flags are never clobbered.
   - Harden `updatePinnedShortcutBadges()` (L196–239): also include any favorite whose ID is present in `ShortcutManagerCompat.getShortcuts(FLAG_MATCH_PINNED)` even if `isPinnedMobile` was false; check and log the `Boolean` return value of `ShortcutManagerCompat.updateShortcuts()` and `ShortcutManager.isRateLimitingActive`.
   - Add `refreshPinnedShortcut(context, item): ShortcutRefreshResult` (`UPDATED`, `RATE_LIMITED`, `NOT_SUPPORTED`, `FAILED`) for the **"Refresh Shortcut"** fallback action.
9. **`app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteIconComposer.kt`**
   - Adjust `drawNumericBadge()` coordinates inside `composeIconBitmap()` (L95) from `(BITMAP_SIZE - 8f, 8f)` inward to the launcher safe zone (e.g., `right = BITMAP_SIZE - 20f`, `top = 20f`, slightly adjusted pill height `48f` / text `24f`) so MIUI 14 / Android 13 circular & squircle masks never clip the numeric badge.
10. **`app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteDialogHelper.kt`**
    - Fix `showAddFavoriteDialog()` (L143–154): capture `val saved = FavoritesManager.addFavorite(context, favorite)` and pass `saved` (not `favorite`) to `FavoriteHomeScreenManager.pinOrSchedule(context, saved, activity)` and `establishBaselineAsync(context, saved)` (only establishing baseline if `!wasAlreadyMonitored`).
    - Fix `showDestinationPickerDialog()` (L257–283): pass `updated` (not stale `favorite`) to `disableShortcut(context, updated)` / `removeProgram(context, updated)`.
    - Wire new `btnRefreshShortcut` (visible on Mobile when `favorite.isPinnedMobile` is true, or when launcher reports it pinned) and `btnBadgeSetup` (opening `FavoriteBadgeDiagnosticsDialog`) inside `showDestinationPickerDialog()`.

### Track C — Badge Engine, Worker, Notifications & Live Diagnostics
11. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeManager.kt`**
    - Persist global `last_scan_at_ms` and per-folder `lastOutcome` (`OK`, `MISSING_OR_UNMOUNTED`, `SAF_REVOKED`) in `ufm_favorite_badge_state`; expose `getLastScanAt(context): Long` and `getFolderDiagnostics(context): List<FolderDiagnosticInfo>`.
    - Guard `establishBaseline()` so it does not clobber a newer completed scan if monitoring was already active with valid state.
    - Move `FavoriteBadgeNotifier.notifyNewFiles()` / `cancelNotification()` calls **outside** `stateLock.withLock`; only advance `lastNotifiedCount` when `notifyNewFiles()` returns `true` (actually posted).
    - Coalesce concurrent `refreshAllMonitoredFolders()` calls cleanly and emit callbacks to registered `BadgeChangeListener`s whenever counts change (on `refreshAllMonitoredFolders`, `markFavoriteSeen`, `markFolderSeenByPath`, `onFavoriteDisabledOrRemoved`).
12. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeWorker.kt`**
    - Remove `.setRequiresBatteryNotLow(true)` constraint from `syncSchedule()` so user-opted background monitoring is not silently stalled when battery is low.
    - Ensure `FavoriteBadgeNotifier.ensureChannel(appCtx)` is called when `syncSchedule()` schedules active work so the notification channel immediately appears in Android / MIUI system settings.
13. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeNotifier.kt`**
    - Expose `ensureChannel(context: Context)` publicly (called at `UfmApplication` startup when background monitoring is active and when enabling background monitoring).
    - Upgrade `canPostNotifications(context)` to check `POST_NOTIFICATIONS` (API 33+), `NotificationManagerCompat.from(context).areNotificationsEnabled()`, AND on API 26+ that `nm.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE`.
    - Add granular status helpers `areAppNotificationsEnabled(context)` and `isChannelEnabled(context)` for `FavoriteBadgeDiagnosticsDialog`.
    - Change `notifyNewFiles(...)` to return `Boolean` (`true` if posted, `false` if suppressed/failed).
14. **`app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt`**
    - Alongside `FavoriteBadgeWorker.syncSchedule(this@UfmApplication)` (L721–726), call `FavoriteBadgeNotifier.ensureChannel(this@UfmApplication)` if any background-monitored favorite exists.

### Track D — Manage Favorites & Favorite Edit UI + Strings + Tests
15. **`app/src/main/res/layout/activity_manage_favorites.xml`** & **`activity_manage_favorites_tv.xml`**
    - Update `cardBadgeInterval` so the interval spinner container (`layoutBadgeIntervalRow`) is visible when any favorite has `backgroundNotify`, while the card itself stays visible whenever any favorite has `monitorNewFiles`, and add an action row below it containing:
      - `btnCheckNow` (**"Check now"**)
      - `btnBadgeSetup` (**"Setup & Diagnostics"**)
    - On TV, style both as `UFMStandard` 3-state focusable `MaterialButton`s (`selector_tv_button`, `app:backgroundTint="@null"`, `tv_button_text_selector`, `focusable="true"`).
16. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ManageFavoritesActivity.kt`**
    - Wire `btnCheckNow` (coalesced off-main-thread `FavoriteBadgeManager.refreshAllMonitoredFolders`, refreshes adapter, shows concise summary toast with total unseen files or "All monitored folders are up to date") and `btnBadgeSetup` (opens `FavoriteBadgeDiagnosticsDialog`, passing `notificationPermissionLauncher` and an `onCheckNow` callback).
    - Register `FavoriteBadgeManager` live listener in `onStart()` / unregister in `onStop()` so background updates refresh the list live.
17. **`app/src/main/res/layout/dialog_favorite_destination.xml`** & **`dialog_favorite_destination_tv.xml`**
    - Inside `layoutBadgeSection` (below `btnMarkSeen`), add `btnRefreshShortcut` (**"Refresh Shortcut"**) and `btnBadgeSetup` (**"Badge & Background Setup"**), styled identically to `btnMarkSeen` on both Mobile and TV.
18. **`app/src/main/res/values/strings.xml`**
    - Add all new `fav_badge_*` strings (Check now, Refresh Shortcut, Setup & Diagnostics dialog titles/statuses/actions/MIUI tips/widget recommendation, scan result toasts). No existing string keys need modification (if any are modified, delete obsolete keys from `values-*/strings.xml`), and run `python -u translate_strings.py verify` as the final implementation step.
19. **`app/src/test/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeManagerTest.kt`**
    - Expand Robolectric tests to cover `lastScanAt` persistence, folder diagnostics outcomes, live listener notification, `FavoritesManager.addFavorite` returning merged item on path collision, and `FavoriteBadgeNotifier` channel/permission checks.

---

## Data Model
- **`ufm_favorite_badge_state` (device-local `SharedPreferences`, excluded from cross-device backup):**
  - Existing per-favorite JSON (`state_<favoriteId>`): add optional field `"lastOutcome": "OK" | "MISSING_OR_UNMOUNTED" | "SAF_REVOKED"` (backward-compatible default `"OK"`).
  - New global key `"last_scan_at_ms": Long` (epoch millis of last completed scan; `0L` if never scanned).
- **`FavoritesManager.FavoriteItem`:** No schema changes (100% backward-compatible with existing JSON and `SettingsBackupManager`).

---

## Dependencies
- **Zero new third-party dependencies.** Uses existing AndroidX Core (`ShortcutManagerCompat`, `NotificationManagerCompat`), WorkManager, Coroutines, Material Components, JUnit 4, and Robolectric.
- **Zero new ProGuard / R8 keep rules.**

---

## Test Plan
1. **Plain-JUnit 4 (`FavoriteBadgeDiffEngineTest`, `FavoriteBadgeDiagnosticsHelperTest`):**
   - Xiaomi/MIUI/HyperOS detection across manufacturer/brand/property combinations.
   - Diagnostics readiness states (all ready, missing notification permission, disabled channel, battery restricted, revoked SAF, unreadable local folder, Android TV mode).
   - Non-destructive empty-reconcile policy (`shouldPreservePinnedFlagOnEmptyReconcile`).
2. **Robolectric (`FavoriteBadgeManagerTest`):**
   - `addFavorite()` returns merged item preserving `existing.id` on path collision.
   - `refreshAllMonitoredFolders()` updates `lastScanAt`, emits live listener callback, detects newly added files after `establishBaseline` and after `markFavoriteSeen`.
   - `FavoriteBadgeNotifier.ensureChannel()` + `canPostNotifications()` + `isChannelEnabled()` behavior.
3. **Build Verification:**
   - `./gradlew :app:testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.settings.FavoriteBadge*"`
   - `./gradlew :app:assembleMobileGoogleDebug :app:assembleTvGoogleDebug`
4. **Translation Verification:**
   - `python -u translate_strings.py verify`
5. **On-Device Manual Verification (during `/test`):**
   - Mobile: Classic List, Classic Grid, Modern Categorized, Custom Canvas (Favorite tile, Pinned Folder card, Custom Tile container), Manage Favorites (**Check now**, **Mark as seen**, **Setup & Diagnostics**), Pinned Shortcut (**Refresh Shortcut**), and Favorites Widget.
   - Android TV: Manage Favorites (**Check now**, **Setup & Diagnostics**), Favorite Edit dialog, verifying 3-state D-pad focus (yellow focus + dark text, crisp white unfocused text, vertical scrollbars, Colorblind Palette).

---

## Risks & Mitigations
- **MIUI / OEM launcher still caches pinned shortcut bitmaps even after `ShortcutManagerCompat.updateShortcuts()` succeeds:** Mitigated by (a) preserving `isPinnedMobile` on empty reconcile, (b) moving the badge into the adaptive safe zone so masks never clip it, (c) offering **Refresh Shortcut** (which can re-push or prompt re-pinning), and (d) explicitly guiding MIUI/OEM users to the **UFM Favorites Home Screen Widget** inside Diagnostics.
- **OEM-specific intents (`com.miui.securitycenter`) unavailable or throwing `SecurityException` / `ActivityNotFoundException` on non-Xiaomi or locked-down ROMs:** Mitigated by wrapping every OEM intent in `try/catch` with `resolveActivity` checks and automatic fallback to `Settings.ACTION_APPLICATION_DETAILS_SETTINGS`.
- **Concurrent `FavoriteBadgeManager` scans from `onResume`, `Check now`, and `FavoriteBadgeWorker`:** Mitigated by coalescing/serializing scan state transitions and updating `lastScanAt` / notifying listeners cleanly on `Dispatchers.Main`.
- **No flavour resource overrides:** Verified `app/src/foss/res/` and `app/src/tv/res/` have zero overrides for any touched layouts or `fav_badge_*` strings.
