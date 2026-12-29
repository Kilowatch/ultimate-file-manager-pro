# Code Review & Security Audit: Favorite Folder Notification Badges (Issue #109)

## Summary
- **Overall Result:** PASS (all Critical, Major, Minor, and Suggestion findings resolved)
- **Security Gate:** PASS (0 unresolved Critical/High security findings)

## Findings & Resolutions

### Critical
1. **Stuck "Checking…" button & `isManualChecking = true` deadlock on `onResume`** (`ManageFavoritesActivity.kt`)
   - **Resolution:** Separated `manualCheckJob` from `badgeRefreshJob` and wrapped `runManualCheckNow()` in `try / finally` with `withContext(NonCancellable + Dispatchers.Main)` so button state always resets cleanly.
2. **`FavoriteBadgeDiagnosticsDialog` lifecycle leak & stale status after returning from System Settings** (`FavoriteBadgeDiagnosticsDialog.kt`)
   - **Resolution:** Attached a `DefaultLifecycleObserver` (`onResume` -> `loadDiagnostics()`, `onDestroy` -> `dialog.dismiss()`, removed in `onDismiss`) so the dialog auto-refreshes after returning from Android/MIUI settings and never leaks windows or coroutines.

### Major
3. **`FavoriteBadgeManager.clearAllState` missing `notifyListeners`** (`FavoriteBadgeManager.kt`)
   - **Resolution:** Added `notifyListeners(appCtx)` inside `clearAllState()`.
4. **Android TV `NestedScrollView` focus/scroll dead zones** (`dialog_favorite_badge_diagnostics_tv.xml`)
   - **Resolution:** Made diagnostic summary cards 1, 4, and 5 D-pad focusable (`android:focusable="true"`, `android:foreground="@drawable/selector_tv_card"`) so D-pad Up/Down scrolls smoothly across all cards on 720p/1080p TV screens.
5. **Double `customCanvasController?.refresh()` per badge event** (`StorageBrowserActivity.kt`)
   - **Resolution:** Removed redundant immediate `customCanvasController?.refresh()` in `favoriteBadgeListener`, letting `loadStorageVolumes()` perform the single refresh on completion.
6. **Version bump in `app/build.gradle.kts` (`2.3.9` / `340`)**
   - **Disposition:** Explicitly requested by user (`"make sure that you make the version v2.3.9 +2 versioncode"`). Retained as requested.

### Minor
7. **Main-thread JSON parsing per folder card in `CustomCanvasCardBinder`** (`CustomCanvasCardBinder.kt`, `CustomCanvasView.kt`)
   - **Resolution:** Added `prepareRenderCache()` called once per render pass in `CustomCanvasView.render()` so `bindFolderCard()` performs O(1) map lookup.
8. **Android 11+ `<queries>` visibility & `CharSequence` extra for MIUI intents** (`AndroidManifest.xml`, `FavoriteBadgeDiagnosticsDialog.kt`)
   - **Resolution:** Declared `<package android:name="com.miui.securitycenter" />` and `<package android:name="com.miui.powerkeeper" />` in `<queries>` and converted `loadLabel(...)` via `.toString()`.
9. **`btnRefreshShortcut` hidden when `isPinnedMobile` was previously wiped** (`FavoriteHomeScreenManager.kt`, `FavoriteDialogHelper.kt`)
   - **Resolution:** Added `isShortcutReportedPinned(context, id)` and checked `favorite.isPinnedMobile || isShortcutReportedPinned(...)`.
10. **Inconsistent notification permission check in `ManageFavoritesActivity`** (`ManageFavoritesActivity.kt`)
    - **Resolution:** Switched `showDestinationPickerDialog`'s `onRequestNotificationPermission` check to `!FavoriteBadgeNotifier.hasRuntimeNotificationPermission(this)`.
11. **Duplicate `FavoriteBadgeWorker.syncSchedule` call** (`ManageFavoritesActivity.kt`)
    - **Resolution:** Removed duplicate call after `FavoritesManager.setBadgePollIntervalMinutes()`.

### Suggestions
12. **Cancel prior `loadDiagnostics()` job before re-launching** (`FavoriteBadgeDiagnosticsDialog.kt`) — Applied via `var loadJob: Job? = null`.
13. **Offload `refreshPinnedShortcut()` from UI thread** (`FavoriteDialogHelper.kt`) — Applied via `CoroutineScope(Dispatchers.IO)` with button disable/re-enable on Main.
