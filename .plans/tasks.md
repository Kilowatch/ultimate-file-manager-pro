# Task List: Notification Badges for Favorite Folders (Issue #107)

## Setup
- [x] [T001] [P] Add new English string resources and `<plurals>` for favorite folder badges, toggles, interval options, Mark as seen, notifications, SAF hint, and TalkBack announcements to `app/src/main/res/values/strings.xml` (do not modify existing English string keys)
- [x] [T002] Create high-contrast rounded badge pill drawable `app/src/main/res/drawable/bg_fav_badge_pill.xml`

## Foundation
- [x] [T003] [P] Create pure-Kotlin `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeDiffEngine.kt` (snapshot diffing, temp-file filtering, `1`–`99`/`99+` formatting, eligibility check, Custom Tile count aggregation, path normalization, `MAX_SNAPSHOT_ENTRIES` cap — zero `android.*` imports)
- [x] [T004] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoritesManager.kt` to add `monitorNewFiles` and `backgroundNotify` fields on `FavoriteItem` (backward-compatible JSON), add `getBadgePollIntervalMinutes` / `setBadgePollIntervalMinutes` (`15`/`30`/`60`), make `notifyWidget` public, and wire cleanup hooks on `removeFavorite` and `clearAllFavorites`
- [x] [T005] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeNotifier.kt` for grouped per-folder Android status-bar notifications (`favorite_folder_badges` channel with `setShowBadge(true)`, Android 13+ `POST_NOTIFICATIONS` guard, direct-to-folder `PendingIntent`, per-folder & summary cancellation)
- [x] [T006] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeManager.kt` managing device-local `"ufm_favorite_badge_state"` SharedPreferences, async local + SAF direct-child scanning, baseline creation, `markFavoriteSeen`, `markFolderSeenByPath`, cleanup on disable/remove, and syncing counts to widget, pinned shortcuts, TV posters, and notifier
- [x] [T007] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeWorker.kt` (`CoroutineWorker` with `WORK_NAME = "favorite_folder_badge_monitor"`, `syncSchedule` scheduling 15/30/60 min periodic work only when `backgroundNotify` is enabled on >= 1 favorite and cancelling work otherwise)

## Feature Implementation
- [x] [T008] Wire `FavoriteBadgeWorker.syncSchedule` into `app/src/main/java/za/kilowatch/ultimatefilemanager/receiver/BootReceiver.kt`, `app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt`, and `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` (`performRestore` clears stale local badge state and reschedules worker)
- [x] [T009] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteIconComposer.kt`, `FavoriteHomeScreenManager.kt`, `FavoritePosterRenderer.kt`, and `TvPreviewManager.kt` to draw numeric badge overlays on Mobile pinned shortcuts via `ShortcutManagerCompat.updateShortcuts()` (with graceful launcher fallback) and refresh TV preview posters when pinned
- [x] [T010] Update `app/src/main/res/layout/widget_item_bookmark.xml` and `app/src/main/java/za/kilowatch/ultimatefilemanager/widget/BookmarkWidgetFactory.kt` to display numeric badges and TalkBack content descriptions on monitored favorite folder rows in the Home Screen Favorites widget
- [x] [T011] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageItem.kt`, `StorageAdapter.kt`, and all 5 tile layouts (`item_storage_card.xml`, `item_storage_card_tv.xml`, `item_storage_grid.xml`, `item_storage_grid_tv.xml`, `item_storage_nested_card.xml`) to render `@+id/txtFavBadgeCount` in both `StorageViewHolder` and `CategoryGroupViewHolder.createChildTileView()` with `ColorblindPalette` contrast, `applyListReflow` support, and TalkBack plurals
- [x] [T012] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt` and `CustomTileActivity.kt` to populate favorite `badgeCount` and aggregated Custom Tile `badgeCount`, run non-blocking `Dispatchers.IO` badge scans in `onResume()`, and expose **Mark as seen** in TV Edit Options
- [x] [T013] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` and `FileBrowserFragment.kt` (`loadDirectory` and `onPause`) so opening or exiting a monitored favorite folder in Standalone, Tabbed, or Twin Window mode clears its badge and dismisses its notification
- [x] [T014] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteDialogHelper.kt` and layouts (`dialog_add_favorite.xml`, `dialog_add_favorite_tv.xml`, `dialog_favorite_destination.xml`, `dialog_favorite_destination_tv.xml`) with opt-in **Notify on new files** and **Background monitoring & notification** glass toggle cards (UFMStandard + Android TV Focused/Selected/Unfocused compliance), **Mark as seen** button, and SAF-revoked hint
- [x] [T015] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ManageFavoritesActivity.kt`, `ManageFavoritesAdapter.kt`, and layouts (`activity_manage_favorites.xml`, `activity_manage_favorites_tv.xml`, `item_manage_favorite.xml`, `item_manage_favorite_tv.xml`) to show badge counts/monitoring indicators, add the UFMStandard **Background check interval** (`15 min` / `30 min` / `1 hour`) dropdown, and handle Android 13+ `POST_NOTIFICATIONS` permission requests

## Code Review
- [x] [T016] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval)

## Polish & Testing
- [x] [T017] Create unit tests `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeDiffEngineTest.kt` (plain JUnit 4) and `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/FavoriteBadgeManagerTest.kt` (Robolectric + JUnit 4), verify they fail on broken logic before confirming green pass
- [x] [T018] Verify no flavour source sets (`app/src/*/res/`, especially `app/src/foss/res/`) override any modified layout or string resources
- [x] [T019] Run unit tests via `./gradlew testMobileGoogleDebugUnitTest` and verify all tests pass
- [x] [T020] Build Mobile debug APK via `./gradlew assembleMobileGoogleDebug` and verify zero errors
- [x] [T021] Build TV debug APK via `./gradlew assembleTvGoogleDebug` and verify zero errors
- [x] [T022] Update `CHANGELOG.md` under the current top version header (`### Added`) with a single batched entry (no version bump)
- [x] [T023] Run `python -u translate_strings.py verify` to sync translations
- [x] [T024] Stage all feature changes (excluding any unrelated dirty submodules) and make a git commit
- [ ] [T025] Run `/reddit` (producing `.plans/reddit-post.md`) — pre-approved; do not pause for approval
