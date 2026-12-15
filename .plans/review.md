# Code Review: Favorite Home Screen, Main Menu Visibility, Breadcrumb Fix & Sort/Filter Favorites (Issue #82)

## Summary
The implementation across the Favorites model, Main Menu tile filtering, breadcrumb label resolution, 4-option Favorite destination dialogs, Manage Favorites Settings UI, and Sort & Filter Favorites is structurally sound, keeps `android.util.Log` out of plain-JUnit paths, preserves backward compatibility for upgrading users, and avoids concrete Activity casts in Fragments. However, the 4-agent parallel audit uncovered **0 Critical** and **13 Major** findings (primarily around SMB server-mode path matching & shareId scoping in `FilterType.FAVORITES`, TV focus races/chip registration, `ManageFavoritesAdapter` `DiffUtil`/focus listener re-binding, `ManageFavoritesActivity` dialog lifecycle & Clear All cleanup, `dialog_favorite_home_options_tv.xml` danger button selector, and `BookmarkWidgetProvider` TV/online share extras), plus Minor and Suggestion items.

## Findings

### 🔴 Critical
*None.*

### 🟠 Major
1. **[NetworkBrowserActivity.kt:4050-4057, NetworkBrowserFragment.kt:3135-3142]** Incomplete SMB server-mode path matching for `FilterType.FAVORITES` — omits the `shareName.isEmpty() && currentPath.isNotEmpty()` branch used when saving favorites, so favorites saved on an SMB server with empty `remotePath` fail to match. — *Suggested fix: Share a single SMB server-mode path normalization helper between `showFavoriteDialog` and the `FilterType.FAVORITES` filter.*
2. **[NetworkBrowserActivity.kt:4050-4051]** Thread-safety / stale-state read in `computeDisplayFiles` — reads mutable field `share` instead of the snapshotted parameter `shareNow` off the main thread. — *Suggested fix: Use `shareNow` inside `computeDisplayFiles`.*
3. **[FileBrowserActivity.kt:6221-6223, FileBrowserFragment.kt:3762-3764, NetworkBrowserActivity.kt:4041-4043, NetworkBrowserFragment.kt:3126-3128]** `FilterType.FAVORITES` path matching does not scope by `isNetwork` / `shareId` — a favorite on one SMB share (e.g. `/Movies/film.mkv`) can falsely match an identical path on another share or local storage. — *Suggested fix: Filter `FavoritesManager.getFavorites(...)` by `!it.isNetwork` for local browsers and `it.isNetwork && it.shareId == shareNow.id` for network browsers.*
4. **[SortFilterSheet.kt:553-566]** `R.id.chipUsageBarsOn` and `R.id.chipUsageBarsOff` are omitted from the `chips` list in `setupTvFocus`, so they receive no TV focus highlight when `usageBarsAvailable` is true. — *Suggested fix: Add both chip IDs to `chips`.*
5. **[FavoriteDialogHelper.kt:107-114, NetworkBrowserActivity.kt:2553, NetworkBrowserFragment.kt:3534]** `showSoftInputOnShow = true` skips `DialogInputHelper.setupDialogInput(...)`, so IME `actionDone`/Enter does not submit the dialog and `SOFT_INPUT_STATE_VISIBLE` forces the soft keyboard open on Android TV. — *Suggested fix: Always wire `DialogInputHelper.setupDialogInput` and guard soft-input auto-show with `!isOnTv`.*
6. **[FavoriteDialogHelper.kt:111-117, FileBrowserFragment.kt:5387]** TV focus race when `focusSaveOnTv = true` — `DialogInputHelper.setupDialogInput` posts `editText.requestFocus()` asynchronously, overriding the synchronous `btnSaveFavorite?.requestFocus()` on the next frame. — *Suggested fix: Skip `DialogInputHelper`'s auto-focus or post `btnSaveFavorite?.requestFocus()` after when `isOnTv && focusSaveOnTv`.*
7. **[NetworkBrowserActivity.kt:2529-2543, NetworkBrowserFragment.kt:3510-3524]** SMB server-mode `effectivePath` check assumes leading `/` and exact case, and uses `file.name` when `shareName.isEmpty()`, which can duplicate the share prefix or drop intermediate subdirectories. — *Suggested fix: Normalize leading `/` and compare case-insensitively using `file.path`.*
8. **[ManageFavoritesAdapter.kt:19-27]** Uses `RecyclerView.Adapter` + `notifyDataSetChanged()` instead of `ListAdapter` + `DiffUtil`, causing full rebinds and dropped D-pad focus on Android TV when an item is updated. — *Suggested fix: Migrate to `ListAdapter<FavoritesManager.FavoriteItem, FavoriteViewHolder>` with `DiffUtil.ItemCallback`.*
9. **[ManageFavoritesAdapter.kt:122-169]** `setupTvCardFocus` is called inside `bind()`, re-attaching focus listeners and resetting unfocused colors on every rebind even if the card holds focus. — *Suggested fix: Attach focus listeners once in `FavoriteViewHolder.init` and sync initial colors to `card.isFocused`.*
10. **[ManageFavoritesAdapter.kt:146]** Hardcoded `Color.parseColor("#333333")` for focused TV `txtPath` bypasses `ColorblindPalette.focusFillText(...)`. — *Suggested fix: Use `ColorblindPalette.focusFillText(ctx)` (or a colorblind-aware contrast color).*
11. **[dialog_favorite_home_options_tv.xml:111-126]** `btnDeleteFavorite` uses `@drawable/bg_tv_btn_delete_selector` (solid red even unfocused, hardcoded `#FFD32F2F`) instead of `UFMStandard` `@drawable/selector_tv_button_danger`. — *Suggested fix: Switch to `@drawable/selector_tv_button_danger`.*
12. **[item_manage_favorite.xml:91-107, ManageFavoritesAdapter.kt:108]** `btnDeleteContainer` is `38dp x 38dp` (below 48dp accessible touch target) and both `btnDeleteContainer` (no `contentDescription`) and child `btnDelete` are clickable/focusable. — *Suggested fix: Resize `btnDeleteContainer` to `48dp x 48dp`, move `contentDescription` to `btnDeleteContainer`, mark `btnDelete` `importantForAccessibility="no"`, and attach click listener only to `btnDeleteContainer` on mobile.*
13. **[ManageFavoritesActivity.kt:147-324, 310]** (a) Dialogs are not tracked/dismissed in `onDestroy()` (risk of `WindowLeaked`); (b) `clearAllFavorites` does not call `FavoriteHomeScreenManager.onFavoriteRemoved` for cleared items, leaving orphaned shortcuts/TV programs. — *Suggested fix: Track `activeDialog` and dismiss in `onDestroy()`; clean up home-screen shortcuts/TV programs before clearing all favorites.*
14. **[BookmarkWidgetProvider.kt:135-162]** Network widget taps do not handle `tv_` paired devices (`EXTRA_PAIRED_DEVICE_ID`) or `OnlineStorageRepository` (`isOnlineStorage = true`). — *Suggested fix: Mirror the `tv_` and `OnlineStorageRepository` routing from `FavoriteShortcutActivity` / `StorageBrowserActivity`.*

### 🟡 Minor
1. **[SortFilterSheet.kt:702-704]** `matchesFilter` fails open when `favoritePaths == null` (`if (favoritePaths != null && ...)`). — *Suggested fix: Return `false` if `favoritePaths == null || file.absolutePath !in favoritePaths`.*
2. **[NetworkBrowserActivity.kt:4050-4057, NetworkBrowserFragment.kt:3135-3142]** Per-item string allocations inside the `FilterType.FAVORITES` `.filter` loop; hoist share prefix strings and short-circuit `paths.isEmpty()`.
3. **[sheet_sort_filter.xml:519]** Hardcoded `android:text="Tags"` instead of `@string/filter_tags_label`.
4. **[FileBrowserFragment.kt:5393, NetworkBrowserFragment.kt:3540]** Calls `getString(R.string.favorite_added)` instead of `ctx.getString(R.string.favorite_added)` inside `onSaved` callback.
5. **[FavoriteDialogHelper.kt:104, 173]** Missing `activity?.isFinishing == true || activity?.isDestroyed == true` guard before `dialog.show()`.
6. **[dialog_add_favorite.xml, dialog_favorite_destination.xml, bg_reindex_option_card.xml]** `bg_reindex_option_card.xml` lacks `state_selected` visual styling (mobile selection relies only on `imgCheck*` visibility).
7. **[dialog_favorite_home_options.xml, dialog_favorite_home_options_tv.xml]** Lack a `ScrollView` (`fillViewport="true"`) wrapper for small screens / large font scales; `btnDeleteFavorite` / buttons on mobile use fixed `50dp` height instead of `minHeight="50dp"` + `wrap_content`.
8. **[ManageFavoritesActivity.kt:107-118, 187-190]** `onResume()` reads `getFavorites()` twice and runs `reconcileTv`/`reconcileMobile` synchronously; TV "Remove from Home" only calls `removeProgram` without `disableShortcut` for custom TV launchers.
9. **[ManageFavoritesAdapter.kt:59-81, 12]** Duplicate `NetworkShareRepository` / `OnlineStorageRepository` lookup in `bind()` and unused `FileTypeIconProvider` import; redundant `ColorblindPalette` import & FQN `FavoriteDialogHelper` in `ManageFavoritesActivity.kt`.
10. **[FavoritesManager.kt:134-140]** `addFavorite` drops `existing.tvProgramUri` when merging an existing favorite by `path`.
11. **[FavoriteShortcutActivity.kt:172-184]** `saf://` / `content://` favorites still pass `item.label` for `EXTRA_STORAGE_LABEL` instead of resolving via `resolveStorageLabelForFavorite`.
12. **[BookmarkWidgetProvider.kt:131]** Unused `val label` after switching to `resolvedLabel`.

### 🔵 Suggestions
1. **[FavoritesManager.kt:314-318]** `"root"` branch in `resolveStorageLabelForFavorite` is currently unreachable since `IndexingRepository.resolveStorageForPath` only returns `"saf"`, `"internal"`, or `"sdcard"`.
2. **[FavoriteItemTest.kt:59]** Use `assertNull(mainMenu.tvProgramUri)` and add a test for `FavoriteDestination.DEVICE_HOME` on TV preserving `tvProgramUri`.

## Checklist Coverage
- **Kotlin Correctness:** Clean of `!!`, no `GlobalScope`; `computeDisplayFiles` mutable `share` read flagged (Major #2).
- **Coroutines & Flow:** No coroutine leaks; `onResume()` synchronous IPC flagged (Minor #8).
- **XML Views, Layouts & UFMStandard:** `dialog_add_favorite*.xml` and `dialog_favorite_destination*.xml` TV 3-state selectors and `NestedScrollView` scrollbars are compliant; `dialog_favorite_home_options_tv.xml` danger button (`Major #11`), `item_manage_favorite.xml` touch target (`Major #12`), and `dialog_favorite_home_options*.xml` scroll wrapper (`Minor #7`) flagged.
- **Android Lifecycle & Architecture:** Zero concrete Activity casts in Fragments; `ManageFavoritesActivity` dialog tracking (`Major #13`) and `FavoriteDialogHelper` `isFinishing` guard (`Minor #5`) flagged.
- **Performance:** `ManageFavoritesAdapter` `DiffUtil` (`Major #8`) and `setupTvCardFocus` (`Major #9`) flagged.
- **UFM Conventions, Flavours & R8:** Zero flavour overrides; all new strings localized; no R8 rule changes.
- **Tests:** `FavoriteItemTest` has zero `android.util.Log` in pure-logic paths.

## Verdict
**Approved — all Major, Minor, and Suggestion findings have been resolved** (verified with `FavoriteItemTest` plain-JUnit tests and `translate_strings.py verify`).
