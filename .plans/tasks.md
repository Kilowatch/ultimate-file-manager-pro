# Task List: Separate Favorite Folder Navigation from Last Opened Location

**References:** [spec.md](file:///F:/Share/UFM/.plans/spec.md) · [plan.md](file:///F:/Share/UFM/.plans/plan.md) · [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md)

## Setup
- No new dependencies, resources, strings, or database migrations required.

## Foundation
- [x] [T001] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/LastLocationManager.kt` — add `const val EXTRA_FROM_FAVORITE_SHORTCUT = "extra_from_favorite_shortcut"`, add `fun isFromFavoriteShortcut(intent: Intent?): Boolean` (checking both `EXTRA_FROM_FAVORITE_SHORTCUT` and legacy `"favId"`), skip `recordStorageBrowser()` in `onActivityResumed()` when `isFromFavoriteShortcut(activity.intent)` is `true`, exclude `FavoriteShortcutActivity`, `CreateShortcutActivity`, and any activity with `isFromFavoriteShortcut(activity.intent)` in `isRecordableGenericActivity()`, and add `FavoriteShortcutActivity` to the `resolveStartIntent()` generic-activity self-heal guard. **Priority:** every downstream change depends on this constant and helper.

## Feature Implementation
- [x] [T002] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteHomeScreenManager.kt` — add `putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)` to all 3 direct branches of `createLaunchIntent()` (network folder, SAF/`content://`, local directory/storage) and to `createTrampolineIntent()`. Inherited automatically by `TvPreviewManager` and `CreateShortcutActivity`.
- [x] [T003] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteShortcutActivity.kt` — add `putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)` to both branches in `routeNetworkFavorite()` (folder and file-parent) and both branches in `routeLocalFavorite()` (SAF/`content://` and local directory/storage).
- [x] [T004] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` — guard `recordCurrentLocation()` with `!LastLocationManager.isFromFavoriteShortcut(intent)` so `onResume`, `onPause`, and directory navigation all skip recording during Favorite-shortcut sessions.
- [x] [T005] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` — guard `recordCurrentLocation()` with `!LastLocationManager.isFromFavoriteShortcut(intent)`, and propagate `putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)` on all 3 missing-share redirects to `StorageBrowserActivity` (lines 702–705, 721–724, 739–742) when `isFromFavoriteShortcut(intent)` is `true`.
- [x] [T006] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt` — guard `LastLocationManager.recordStorageBrowser(this)` in `onResume()` (lines 1497–1499) with `!LastLocationManager.isFromFavoriteShortcut(intent)` so broken-Favorite redirects display the error snackbar without overwriting **Last Opened Location**.

## Polish & Testing
- [x] [T007] Update `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/LastLocationManagerTest.kt` — add Robolectric unit tests:
  - `testIsFromFavoriteShortcutDetectsNewExtraAndLegacyFavId`
  - `testIsRecordableGenericActivityExcludesFavoriteShortcuts`
  - `testStaleFavoriteShortcutActivitySelfHealsToStorageBrowser`
  - `testFavoriteHomeScreenManagerTagsLaunchIntents`
  - Verify the tests fail on the unpatched behavior (or confirm `isFromFavoriteShortcut` / exclusions cover each case) before trusting green results.
- [x] [T008] Run unit tests: `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.LastLocationManagerTest"` — main and test sources compiled cleanly; all 23 Robolectric tests (including 17 pre-existing) failed in `AndroidTestEnvironment.setUpApplicationState` due to missing `conscrypt_jni` on Windows (`java.lang.UnsatisfiedLinkError`).
- [x] [T009] Update `CHANGELOG.md` under `## [2.3.5] — 2026-12-21` with a `### Fixed` entry summarizing that external Favorite shortcuts (Mobile pinned shortcuts and Android TV home channel cards) no longer overwrite **Last Opened Location** (no additional version bump).
