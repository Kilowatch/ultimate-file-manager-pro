# Task List: Favorite Home Screen, Main Menu Visibility & Breadcrumb Fix (Issue #82)

## Setup
- [x] [T001] Add new English string resources to `app/src/main/res/values/strings.xml` for the 4 destination options (`Favorite only (None)`, `UFM Main Menu`, `Device Home Screen`, `Both`) with descriptions, Manage Favorites status badges, and context-aware removal actions.
- [x] [T002] If any existing English string keys in `strings.xml` are modified, delete those modified keys from all non-English `app/src/main/res/values-*/strings.xml` files.

## Foundation
- [x] [T003] [P] Update `FavoritesManager.kt` — add `showOnMainMenu: Boolean = false` to `FavoriteItem`, add `FavoriteDestination` (`NONE`, `MAIN_MENU`, `DEVICE_HOME`, `BOTH`) and mapping helpers, implement backward-compatible `fromJson()` defaulting missing `showOnMainMenu` to `!isStorageTileFavorite`, preserve `showOnMainMenu` on merge in `addFavorite()`, and add `resolveStorageLabelForFavorite(context, path, isNetwork, shareId)`.
- [x] [T004] [P] Add plain-JUnit unit tests for `FavoritesManager.FavoriteItem` JSON serialization/deserialization (all 4 destination states + legacy JSON missing `showOnMainMenu`) and `FavoriteDestination` mapping; verify tests fail before/without the new model logic before trusting a green pass.

## Feature Implementation
- [x] [T005] [P] Update `StorageBrowserActivity.kt` — filter Main Menu favorite tiles by `fav.showOnMainMenu` in `buildAllKnownTiles()` and `loadStorageVolumes()`, and update the `isFavoriteTile` click handler to pass `FavoritesManager.resolveStorageLabelForFavorite(...)` for `EXTRA_STORAGE_LABEL` instead of `item.label`.
- [x] [T006] Update `FavoriteShortcutActivity.kt` and `BookmarkWidgetProvider.kt` to pass `FavoritesManager.resolveStorageLabelForFavorite(...)` for `EXTRA_STORAGE_LABEL` instead of `item.label` / `label` so all favorite launch paths produce non-duplicated breadcrumbs.
- [x] [T007] Update `dialog_add_favorite.xml` and `dialog_add_favorite_tv.xml` to replace `rowAddToHomeScreen` / `switchAddToHomeScreen` with the 4 `UFMStandard` glass option cards (`optFavNone`, `optFavMainMenu`, `optFavDeviceHome`, `optFavBoth`) with titles and explanatory subtitles inside a fading-scrollbar `NestedScrollView` (ensuring TV Focused, Selected/Checked, and Unfocused readability).
- [x] [T008] Create `dialog_favorite_destination.xml` and `dialog_favorite_destination_tv.xml` for editing a favorite's destination state from Manage Favorites, adhering to `UFMStandard` on both Mobile and Android TV.
- [x] [T009] [P] Create `FavoriteDialogHelper.kt` (`za.kilowatch.ultimatefilemanager.shortcuts`) implementing `showAddFavoriteDialog(...)` and `showDestinationPickerDialog(...)` with 4-option selection, unsupported-pinning hiding on Mobile, validation, `FavoritesManager` persistence, and `FavoriteHomeScreenManager` pin/unpin calls.
- [x] [T010] Update all 5 browser call sites (`FileBrowserActivity.kt`, `FileBrowserFragment.kt`, `NetworkBrowserActivity.kt`, `NetworkBrowserFragment.kt`, `FlatViewActivity.kt`) to delegate `showFavoriteDialog(...)` to `FavoriteDialogHelper.showAddFavoriteDialog(...)` (preserving SMB `isServerMode` `effectivePath` resolution in the network browsers).
- [x] [T011] Update `item_manage_favorite.xml`, `item_manage_favorite_tv.xml`, and `ManageFavoritesAdapter.kt` to display a visible destination status badge (`Favorite only (None)`, `UFM Main Menu`, `Device Home Screen`, or `Both`) on each favorite row and support row-tap to edit destination.
- [x] [T012] Update `dialog_favorite_home_options.xml`, `dialog_favorite_home_options_tv.xml`, and `ManageFavoritesActivity.kt` to open `FavoriteDialogHelper.showDestinationPickerDialog(...)` on row tap and adapt the delete (trashcan) options dynamically to the item's active state (`Remove from UFM Main Menu`, `Remove from Device Home Screen`, `Remove from both (keep as Favorite only)`, `Delete favorite`).

- [x] [T013] Add `FilterType.FAVORITES` to `SortFilterSheet.kt`, add the **Favorites** filter chip to `sheet_sort_filter.xml` and `sheet_sort_filter_tv.xml`, and add its label mapping in `FolderSortManagerAdapter.kt` (appended after `OTHER` to preserve existing ordinal compatibility for both Global and This Folder scopes).
- [x] [T014] Implement `FilterType.FAVORITES` filtering in all 4 browsers (`FileBrowserActivity.kt`, `FileBrowserFragment.kt`, `NetworkBrowserActivity.kt`, `NetworkBrowserFragment.kt`) so both **Global** and **This Folder** scopes show favorited files and folders (including `Favorite only (None)` items and SMB `isServerMode` paths).

## Polish & Testing
- [x] [T015] Verify no conflicting resource overrides exist in `app/src/foss/res/`, `app/src/tv/res/`, or other flavour source sets for modified `main/res/` layouts and strings.
- [x] [T016] Run unit tests via `./gradlew testMobileGoogleDebugUnitTest` and verify all pass.
- [x] [T017] Build debug APK via `./gradlew assembleMobileGoogleDebug` (single variant per command) and verify clean compilation.
- [x] [T018] Run `python -u translate_strings.py verify` to sync translations.
