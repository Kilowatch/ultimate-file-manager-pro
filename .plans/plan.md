# Implementation Plan: Favorite Home Screen, Main Menu Visibility & Breadcrumb Fix (Issue #82)

## Goals
- Replace the ambiguous "Add to home screen" toggle in the "Name Favorite" dialog with 4 explicit, self-explanatory destination options: **Favorite only (None)** *(default)*, **UFM Main Menu**, **Device Home Screen**, and **Both**.
- Ensure items only appear on UFM's Main Menu when **UFM Main Menu** or **Both** is selected, and only pin to the Android launcher / TV channel when **Device Home Screen** or **Both** is selected.
- Update **Manage Favorites** in Settings to show each item's current destination badge, allow editing the destination state, and provide context-aware delete/remove options.
- Fix the duplicated folder name in the breadcrumb trail (e.g., `Home / Apps / Apps` → `Home / Internal Storage / Apps`) when opening favorited folders from UFM's Main Menu, Device Home Screen shortcuts, or the Favorites/Bookmark widget.
- Maintain 100% backward compatibility for upgrading users and older settings backups, and comply with `UFMStandard` on both Mobile and Android TV.

## Architecture Overview
1. **Data Model (`FavoritesManager.FavoriteItem`)**: Add `showOnMainMenu: Boolean = false` with an explicit JSON presence check in `fromJson()` so pre-upgrade favorites (which lack the key) default `showOnMainMenu = !isStorageTileFavorite` (`true` for normal favorites). Add a `FavoriteDestination` enum (`NONE`, `MAIN_MENU`, `DEVICE_HOME`, `BOTH`) and mapping helpers.
2. **Main Menu Filtering (`StorageBrowserActivity`)**: Filter `FavoritesManager.getFavorites()` by `fav.showOnMainMenu` in both `buildAllKnownTiles()` and `loadStorageVolumes()`, while keeping `BookmarkWidgetFactory` unfiltered so all favorites (including `Favorite only (None)`) appear in the widget.
3. **DRY Dialog Helper (`FavoriteDialogHelper`)**: Extract the "Name Favorite" dialog and a reusable 4-option destination picker into a shared helper used by all 5 browser call sites (`FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, `NetworkBrowserFragment`, `FlatViewActivity`) as well as `ManageFavoritesActivity`.
4. **Manage Favorites (`ManageFavoritesActivity` & `ManageFavoritesAdapter`)**: Add a destination status badge to each row, tap-to-edit destination picker, and dynamic context-aware removal options in `showHomeOptionsDialog()`.
5. **Breadcrumb Resolution (`FavoritesManager` + 3 Launch Sites)**: Resolve the true storage volume / network account label for `EXTRA_STORAGE_LABEL` instead of passing `favorite.label` when launching a favorite from `StorageBrowserActivity`, `FavoriteShortcutActivity`, or `BookmarkWidgetProvider`.

## Files to Create
### `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteDialogHelper.kt` — Shared Favorite & Destination Dialog Helper
- **What:** Centralizes the "Name Favorite" dialog and the 4-option destination picker dialog (used by all 5 browser entry points and `ManageFavoritesActivity`).
- **Key details:**
  - `showAddFavoriteDialog(context, activity, isTv, originalName, path, isFolder, isNetwork, shareId, onSaved)`
  - `showDestinationPickerDialog(context, activity, isTv, favorite, onUpdated)`
  - Handles `UFMStandard` glass dialog styling, Mobile vs. TV option card selection states, hiding `Device Home Screen` and `Both` when `!isTv && !FavoriteHomeScreenManager.isMobilePinSupported(context)`, and calling `FavoriteHomeScreenManager.pinOrSchedule` / `disableShortcut` / `removeProgram` when needed.

### `app/src/main/res/layout/dialog_favorite_destination.xml` & `dialog_favorite_destination_tv.xml` — Destination Picker Dialog Layouts
- **What:** Mobile and Android TV `UFMStandard` glass dialogs for changing an existing favorite's destination state from Manage Favorites.
- **Key details:** Embeds the same 4 glass option cards (`Favorite only (None)`, `UFM Main Menu`, `Device Home Screen`, `Both`) with descriptions, plus `Save` and `Cancel` buttons.

## Files to Modify
### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FavoritesManager.kt`
- **What:** Add `showOnMainMenu`, `FavoriteDestination`, backward-compatible JSON deserialization, and `resolveStorageLabelForFavorite(...)`.
- **Key details:**
  - `FavoriteItem`: add `val showOnMainMenu: Boolean = false`.
  - `FavoriteItem.fromJson()`: `val showOnMainMenu = if (json.has("showOnMainMenu")) json.optBoolean("showOnMainMenu", false) else !isStorageTileFavorite`.
  - `addFavorite()`: preserve `showOnMainMenu = favorite.showOnMainMenu || existing.showOnMainMenu` when merging by `path`.
  - `resolveStorageLabelForFavorite(context, path, isNetwork, shareId)`: resolves local volume label via `IndexingRepository.resolveStorageForPath(path)` (mapping `"internal"` → `R.string.storage_internal`, `"sd"` → `R.string.storage_sd_card`, `"usb"` → `R.string.storage_usb`, `"root"` → `R.string.storage_root`, `"saf"` → `SafLocationRepository` display name) or network/cloud share name (`NetworkShareRepository` / `OnlineStorageRepository` / `PairingManager`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`
- **What:** Filter Main Menu favorite tiles by `fav.showOnMainMenu` and fix `EXTRA_STORAGE_LABEL` on favorite tile click.
- **Key details:**
  - `buildAllKnownTiles()` (L542) and `loadStorageVolumes()` (L5729): skip if `fav.isStorageTileFavorite || !fav.showOnMainMenu`.
  - `isFavoriteTile` click handler (L3597–3659): pass `FavoritesManager.resolveStorageLabelForFavorite(...)` for `EXTRA_STORAGE_LABEL` instead of `item.label`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteShortcutActivity.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/widget/BookmarkWidgetProvider.kt`
- **What:** Fix `EXTRA_STORAGE_LABEL` when opening a favorite from a pinned/TV shortcut or home-screen widget.
- **Key details:** Replace `item.label` / `label` with `FavoritesManager.resolveStorageLabelForFavorite(...)` in `routeNetworkFavorite` / `routeLocalFavorite` and `ACTION_OPEN_BOOKMARK`.

### `app/src/main/res/layout/dialog_add_favorite.xml` & `dialog_add_favorite_tv.xml`
- **What:** Replace `rowAddToHomeScreen` / `switchAddToHomeScreen` with the 4 `UFMStandard` option cards (`optFavNone`, `optFavMainMenu`, `optFavDeviceHome`, `optFavBoth`) with title + explanatory subtitle inside a fading-scrollbar `NestedScrollView`.
- **Key details:** TV layout uses `@drawable/bg_tv_reindex_option_card` / `@drawable/selector_tv_button` with yellow focus, accent-tinted selected state, and bright white unfocused text.

### `FileBrowserActivity.kt`, `FileBrowserFragment.kt`, `NetworkBrowserActivity.kt`, `NetworkBrowserFragment.kt`, `FlatViewActivity.kt`
- **What:** Replace duplicated `showFavoriteDialog` implementations with calls to `FavoriteDialogHelper.showAddFavoriteDialog(...)`.
- **Key details:** Keep `NetworkBrowserActivity` / `NetworkBrowserFragment` SMB `isServerMode` `effectivePath` resolution intact before passing `path` to `FavoriteDialogHelper`.

### `ManageFavoritesActivity.kt`, `ManageFavoritesAdapter.kt`, `item_manage_favorite.xml`, `item_manage_favorite_tv.xml`, `dialog_favorite_home_options.xml`, `dialog_favorite_home_options_tv.xml`
- **What:** Display destination status badge on each row, open destination picker on row tap, and adapt delete/remove dialog buttons to the item's active state (`Favorite only`, `UFM Main Menu`, `Device Home Screen`, or `Both`).

### `SortFilterSheet.kt`, `sheet_sort_filter.xml`, `sheet_sort_filter_tv.xml`, `FolderSortManagerAdapter.kt`, & 4 Browsers (`FileBrowserActivity.kt`, `FileBrowserFragment.kt`, `NetworkBrowserActivity.kt`, `NetworkBrowserFragment.kt`)
- **What:** Add `FilterType.FAVORITES` (appended after `OTHER` so existing ordinals 0–7 stay backward-compatible) to **Sort & Filter** for both **Global** and **This Folder** scopes.
- **Key details:**
  - `SortFilterSheet.kt` + `sheet_sort_filter.xml` / `sheet_sort_filter_tv.xml`: Add `chipFavorites` (`@string/filter_favorites`) in the File Type filter chip group, wired identically for `Scope.GLOBAL` and `Scope.FOLDER` via `SortFilterPreferenceManager` (which already persists `filterType.ordinal` for both scopes).
  - `FolderSortManagerAdapter.kt`: Add `FilterType.FAVORITES` branch in the filter label `when` block.
  - `FileBrowserActivity.kt`, `FileBrowserFragment.kt`, `NetworkBrowserActivity.kt`, `NetworkBrowserFragment.kt`: When `filterType == FilterType.FAVORITES`, match items (files and folders) present in `FavoritesManager.getFavorites(context)` (accounting for SMB `isServerMode` path normalization in network browsers).

### `app/src/main/res/values/strings.xml`
- **What:** Add translatable strings for the 4 destination options, descriptions, status badges, and new removal actions.

## Data Model
- `enum class FavoriteDestination { NONE, MAIN_MENU, DEVICE_HOME, BOTH }`
- `FavoriteItem.showOnMainMenu: Boolean = false` (JSON key `"showOnMainMenu"`; omitted in pre-upgrade JSON → defaults to `!isStorageTileFavorite` for seamless upgrade and backup restore compatibility).

## Dependencies
- None (uses existing AndroidX, Material 3, and UFM internal components).

## Test Plan
- **Unit tests (plain JUnit):** Test `FavoriteItem.toJson()` / `fromJson()` for new items (`NONE`, `MAIN_MENU`, `DEVICE_HOME`, `BOTH`) and legacy JSON missing `"showOnMainMenu"` (verifying upgrade backward compatibility).
- **Build verification:** Compile debug & release variants (`./gradlew assembleMobileGoogleDebug`).
- **Manual / Device verification:**
  - Verify all 4 destination options in "Name Favorite" across Standalone, Tabbed, Twin Window, and Flat View on Mobile and TV.
  - Verify Main Menu tile visibility, Device Home Screen pinning, Favorites Widget, Manage Favorites badges/editing/deletion, and non-duplicated breadcrumbs (`Home / Internal Storage / Apps`).

## Risks & Mitigations
- **Pre-upgrade favorites disappearing from Main Menu:** Mitigated by defaulting missing `"showOnMainMenu"` JSON field to `!isStorageTileFavorite` (`true`).
- **TV focus/readability regressions:** Mitigated by reusing `bg_tv_reindex_option_card`, `selector_tv_button`, and `tv_button_text_selector` with explicit Focused, Selected, and Unfocused states.
- **Fragment Activity cast issues:** Mitigated by passing `Context` and `FragmentActivity?` cleanly to `FavoriteDialogHelper` with zero `(activity as? FileBrowserActivity)` casts.
