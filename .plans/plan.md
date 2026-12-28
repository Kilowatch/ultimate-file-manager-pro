# Implementation Plan: Show Configurable Recent Files on Home Page (Mobile)

## Goals
Implement GitHub Issue #100 (extended with custom file count) per [spec.md](file:///F:/Share/UFM/.plans/spec.md):
- Mobile-only feature (strictly excluded from Android TV Settings and Main Menu) across all mobile store flavours (Google Play, Amazon, FOSS / F-Droid).
- Disabled (`false`) by default; enabled via a mobile-only Settings toggle, with a dependent custom-count setting (`1` to `200`, default `5`) — both automatically persisted and included in Settings Backup & Restore.
- Creates a new built-in Main Menu category (`CATEGORY_RECENT_FILES`, titled **Recent Files**) visible **only** in **Modern Categorized** view mode on Mobile when enabled, and completely hidden when disabled or in Classic List / Classic Grid / Custom Canvas / Picker / Custom Tile modes.
- Positioned immediately below **Storage** by default, expanded by default, collapsible and reorderable like other built-in categories.
- Displays up to the user's configured count (`1..200`, default `5`) of most recent local files sourced from `RecentsRepository`, each with an async thumbnail preview (or file-type fallback icon), cleanly ellipsized file name, metadata subtitle, and quick tap-to-open action, plus compact loading, empty, tracking-disabled, and storage-permission states.

## Architecture Overview

```
RecentsSettingsManager (ufm_recents_prefs)
   ├── KEY_ENABLED (existing, default true)
   ├── KEY_SHOW_ON_HOME_PAGE (new, default false)
   └── KEY_HOME_PAGE_COUNT (new, Int, default 5, clamped 1..200)
            │
            ├── SettingsActivity (mobile-only switch row + dependent count row below cardMainMenuViewMode)
            └── StorageIndexerActivity (mobile-only switch row + dependent count row inside cardRecents)
                        │
                        └── HomeRecentCountDialog (shared UFMStandard glass dialog: presets + custom number input 1..200)
            │
            ▼
StorageBrowserActivity (Mobile, !isTv, !isAnyPickerMode, MODERN_CATEGORIZED)
   ├── Reads maxCount = RecentsSettingsManager.getHomePageCount(this)
   ├── Observes RecentsRepository.observeRecentFiles(limit = computeHomeRecentsQueryLimit(maxCount))
   ├── Runs lightweight RecentsChangeWatcher + refresh(forceFullScan = false) when active
   ├── Computes HomeRecentFilesState (Loading / TrackingDisabled / PermissionRequired / Empty / Ready)
   └── Pushes state to StorageAdapter.updateHomeRecentFilesState(state)
            │
            ▼
StorageAdapter (CategoryGroupViewHolder for CATEGORY_RECENT_FILES)
   ├── Renders standard 24dp glass category group card (item_storage_category_group.xml)
   ├── Rejects child-tile drag-and-drop into CATEGORY_RECENT_FILES (whole-category reorder preserved)
   ├── Expanded body renders:
   │    ├── Ready (<= 10 items): direct rows inside layoutCategoryItems (zero nested-scroll friction) + compact "View all" footer
   │    ├── Ready (> 10 items): bounded-height inner RecyclerView (HomeRecentFilesListAdapter)
   │    │     with vertical fading scrollbars & view recycling so 11..200 items stay silky smooth + compact "View all" footer
   │    └── Loading / Empty / PermissionRequired / TrackingDisabled: item_home_recent_status.xml
   ├── Async thumbnails via HomeRecentThumbnailLoader (Coil 3 + LocalThumbnailCacheManager +
   │   FFmpegThumbnailHelper / AudioCoverHelper / ApkIconHelper + FileTypeIconProvider fallback)
   └── Tap invokes StorageBrowserActivity.openHomeRecentFile(item, transitionView)
       (verifies existence -> FileViewerRouter.openFile -> ACTION_VIEW fallback)
```

### Key Architectural Decisions
1. **Preference Storage & Automatic Backup (`ufm_recents_prefs`):**
   - Store `KEY_SHOW_ON_HOME_PAGE = "recents_show_on_home_page"` (default `false`) and `KEY_HOME_PAGE_COUNT = "recents_home_page_count"` (Int, default `5`, clamped `1..200` via `coerceIn(MIN_HOME_PAGE_COUNT, MAX_HOME_PAGE_COUNT)` where `MAX_HOME_PAGE_COUNT = RecentsRepository.MAX_RECENTS_LIMIT = 200`) in `RecentsSettingsManager` (`PREFS_NAME = "ufm_recents_prefs"`).
   - `ufm_recents_prefs` and `ufm_main_menu_prefs` are **already registered** in `SettingsBackupManager.kt` (`getAvailableBackupItems()` L307, L354 and `parseBackupContent()` L749, L790), so backup/restore works automatically with zero backup-version bump and full backward compatibility.
2. **Custom Count Dialog (`UFMStandard` Glass Dialog):**
   - Shared helper `HomeRecentCountDialog.show(context, currentCount, onSaved)` called from both `SettingsActivity` and `StorageIndexerActivity` so there is a single source of truth for validation and UI.
   - Strictly follows `UFMStandard`: `@drawable/bg_dialog_glass`, `MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)`, transparent window background, `TextInputLayout` (OutlinedBox) + `TextInputEditText` (`inputType="number"`, max length 3), quick-select preset chips (`3`, `5`, `10`, `20`) that fill the input field for one-tap convenience, inline error validation for blank / `< 1` / `> 200` / non-numeric input, and embedded stacked buttons (Primary `MaterialButton` on top, Secondary TextButton Cancel below).
3. **Reuse `CategoryGroupViewHolder` with Explicit Opt-In Guard & Dual-Scale Rendering:**
   - `CustomTileActivity` and `StorageBrowserActivity` picker modes (`isAnyPickerMode`) reuse `StorageAdapter` in `MODERN_CATEGORIZED` mode.
   - Add `var showHomeRecentFilesCategory: Boolean = false` on `StorageAdapter` (default `false`), set to `true` **only** in `StorageBrowserActivity` when `!isTv && !isAnyPickerMode && RecentsSettingsManager.isShowOnHomePageEnabled(this)`.
   - Inside `CategoryGroupViewHolder`, `CATEGORY_RECENT_FILES` uses the exact same 24dp glass outer card (`item_storage_category_group.xml`) and header (reusing existing registered `R.drawable.ic_history` — no new `ic_*.xml` icon registration needed).
   - **Performance for small vs. large custom counts (`1..200`):**
     - When `items.size <= INLINE_ROW_THRESHOLD` (`10`, covering the default `5` and common small counts): directly inflate `item_home_recent_file.xml` inside `layoutCategoryItems` so there is zero nested-scrolling friction.
     - When `items.size > INLINE_ROW_THRESHOLD` (`11..200`): inflate a compact container (`item_home_recent_list_container.xml`) containing a bounded-height (`420dp` maxHeight) `RecyclerView` backed by `HomeRecentFilesListAdapter` with `android:scrollbars="vertical"` and `android:fadeScrollbars="true"` (per `UFMStandard`) and parent-touch-intercept handling for smooth scrolling inside the category card. This guarantees recycling and viewport-only thumbnail loading even if a user configures `100` or `200` items.
4. **Category Ordering Preservation (Existing Users & Toggle Off/On):**
   - Add `CATEGORY_RECENT_FILES = "category_recent_files"` directly after `CATEGORY_STORAGE` in `MainMenuViewModeManager.DEFAULT_CATEGORY_ORDER`.
   - Update `MainMenuViewModeManager.loadCategoryOrder(context)` so that if `CATEGORY_RECENT_FILES` is missing from an existing user's saved `main_menu_category_order`, it is inserted **immediately after `CATEGORY_STORAGE`** (index `storageIdx + 1`, or `0` if absent) instead of appended at the bottom.
   - Update `StorageAdapter.onDragFinished()` to preserve any hidden built-in categories (such as `CATEGORY_RECENT_FILES` when disabled) at their relative saved position instead of dropping them when other categories are reordered.
   - Update `MainMenuViewModeManager.isCategoryExpanded(context, categoryId)` so `defaultExpanded = (categoryId == CATEGORY_STORAGE || categoryId == CATEGORY_RECENT_FILES)`.
5. **Prevent Tile Drag-and-Drop Into `CATEGORY_RECENT_FILES`:**
   - Return `false` on `ACTION_DRAG_STARTED` in `CategoryGroupViewHolder`'s `cardCategoryGroup` and `layoutCategoryItems` drag listeners when `catId == CATEGORY_RECENT_FILES`, preventing regular menu tiles from being dropped into the Recent Files category while keeping whole-category `ItemTouchHelper` reordering fully intact.
6. **Settings Search Compatibility (`originalVisibilities`):**
   - In `SettingsActivity.kt`, when toggling `switchHomeRecentFiles` dynamically shows/hides `cardHomeRecentFilesCount` and `dividerHomeRecentFilesCount`, update `originalVisibilities[v] = v.visibility` (matching `SettingsActivity.kt` L3577–3585) so clearing Settings Search never clobbers the dependent row's visibility.
7. **Freshness, Zero-Overhead When Disabled, and Plain-JUnit Testability:**
   - Keep `HomeRecentFilesState`, `resolveHomeRecentFilesState`, `computeHomeRecentsQueryLimit`, `parseHomeRecentsCountInput`, and `mergeCategoryOrder` completely free of `android.util.Log` so they can be unit tested directly in plain JUnit.
   - Compute query limit dynamically as `minOf(RecentsRepository.MAX_RECENTS_LIMIT, maxCount + 15)` so that even if a few top DB rows were deleted externally before `purgeNonExistentFiles()` runs, up to `maxCount` surviving files are still emitted.
   - Restart Flow observation automatically whenever `maxCount` changes upon returning to `StorageBrowserActivity.onResume()`.
   - Only collect the `Flow` and run `RecentsChangeWatcher` while `!isTv && !isAnyPickerMode && viewMode == MODERN_CATEGORIZED && isShowOnHomePageEnabled && isTrackingEnabled`. Cancel/stop immediately in `onPause()` or when disabled.
   - **Resource Flavour Sweep:** Confirmed `app/src/foss/res/`, `app/src/tv/res/`, `app/src/google/res/`, `app/src/amazon/res/`, `app/src/mobile/res/`, and `app/src/nonfoss/res/` have **no** overrides for Main Menu, Settings, or Recents layouts/strings.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/HomeRecentFilesState.kt` — Pure state model, validation & resolver
- **What:** Defines the UI state sealed hierarchy, count constants, pure input validation, query-limit helper, and pure state resolution logic.
- **Key details:**
  - `const val HOME_RECENTS_MIN_COUNT = 1`
  - `const val HOME_RECENTS_DEFAULT_COUNT = 5`
  - `const val HOME_RECENTS_MAX_COUNT = 200` (matches `RecentsRepository.MAX_RECENTS_LIMIT`)
  - `const val HOME_RECENTS_INLINE_THRESHOLD = 10`
  - `const val HOME_RECENTS_QUERY_BUFFER = 15`
  - `fun clampHomeRecentsCount(count: Int): Int = count.coerceIn(HOME_RECENTS_MIN_COUNT, HOME_RECENTS_MAX_COUNT)`
  - `fun computeHomeRecentsQueryLimit(maxCount: Int): Int = minOf(HOME_RECENTS_MAX_COUNT, clampHomeRecentsCount(maxCount) + HOME_RECENTS_QUERY_BUFFER)`
  - `fun parseHomeRecentsCountInput(raw: String): Int?` — trims `raw`, parses strictly positive Int within `HOME_RECENTS_MIN_COUNT..HOME_RECENTS_MAX_COUNT`, returns `null` if blank/non-numeric/out-of-range.
  - `sealed class HomeRecentFilesState`: `Loading`, `TrackingDisabled`, `PermissionRequired`, `Empty`, `Ready(val items: List<RecentFileItem>)`
  - `fun resolveHomeRecentFilesState(isTrackingEnabled: Boolean, hasAccess: Boolean, isLoading: Boolean, items: List<RecentFileItem>, maxCount: Int = HOME_RECENTS_DEFAULT_COUNT): HomeRecentFilesState` (no `android.util.Log`, plain-JUnit testable).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/HomeRecentThumbnailLoader.kt` — Async thumbnail & fallback icon loader
- **What:** Encapsulates off-main-thread thumbnail loading and file-type fallback icon rendering for home page recent file rows.
- **Key details:**
  - Accepts `context`, `imageView`, `RecentFileItem`, and a lifecycle-bound `CoroutineScope`.
  - Respects `ThumbnailPreferenceManager.isEnabled(context)`.
  - First sets the appropriate fallback icon via `IconCustomizationManager.applyFileIcon(...)` / `FileTypeIconProvider.iconForFile(context, file)` tinted with `DefaultIconColorManager.getMobileIconTint(context)` with `ScaleType.CENTER_INSIDE` (never leaves a blank box).
  - For thumbnail-capable types (images via `FileViewerRouter.IMAGE_EXTENSIONS`, videos via `FileAdapter.VIDEO_EXTENSIONS`, audio via `FileViewerRouter.isAudio`, APKs via `ApkIconHelper.isApkOrBundle`):
    - Checks `LocalThumbnailCacheManager.getInstance(context).getThumbnail(file)` first, then loads via Coil 3 (`size(128, 128)`, `precision(Precision.INEXACT)`, `scale(Scale.FILL)`, `allowHardware(true)`), or `FFmpegThumbnailHelper` / `contentResolver.loadThumbnail` (SAF videos, API 29+) / `AudioCoverHelper` / `ApkIconHelper` on `Dispatchers.IO`.
    - Switches `ImageView` to `ScaleType.CENTER_CROP` + clears tint when a real thumbnail loads; reverts cleanly to tinted fallback icon on decode error.
  - Tags the `ImageView` with `item.uriOrPath` and exposes `cancel(imageView)` to cancel active jobs/Coil requests on rebind or recycle.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/HomeRecentFilesListAdapter.kt` — Inner RecyclerView adapter for large custom counts (> 10)
- **What:** Compact `RecyclerView.Adapter` sharing the exact same row layout (`item_home_recent_file.xml`) and row-binding helper (`bindHomeRecentFileRow`) used for inline rows, ensuring smooth view recycling and viewport-only thumbnail loading when the user configures `11..200` items.
- **Key details:**
  - Uses `DiffUtil` (or `uriOrPath` + `lastModified` diff) to avoid flicker on live updates.
  - Cancels pending thumbnail loads in `onViewRecycled`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/HomeRecentCountDialog.kt` — Shared `UFMStandard` glass dialog for custom count
- **What:** Displays a mobile glass dialog allowing the user to select a preset (`3`, `5`, `10`, `20`) or type any custom integer from `1` to `200`.
- **Key details:**
  - Uses `MaterialAlertDialogBuilder(context, R.style.UFM_Dialog).setView(dialogView).create()` + `dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))`.
  - Validates via `parseHomeRecentsCountInput(raw)`; displays inline `tilRecentCount.error` (`@string/settings_home_recent_count_error`) if invalid without dismissing the dialog.
  - On Save: persists via `RecentsSettingsManager.setHomePageCount(context, parsed)` and invokes `onSaved(parsed)`.

### `app/src/main/res/layout/item_home_recent_file.xml` — Compact mobile recent-file row
- **What:** Row layout for each recent file inside the Recent Files category card.
- **Key details:**
  - Matches `item_storage_nested_card.xml` visual tokens: borderless transparent `MaterialCardView` (`cardCornerRadius="0dp"`, `strokeWidth="0dp"`, `rippleColor="@color/mobile_glass_ripple"`), 1dp hairline divider (`layout_marginStart="72dp"`, `@color/mobile_glass_stroke`, hidden on index 0), `paddingHorizontal="16dp"`, `paddingVertical="11dp"`.
  - Left: 44dp × 44dp rounded-square `MaterialCardView` (`cardCornerRadius="10dp"`, `strokeWidth="1dp"`, `strokeColor="@color/mobile_glass_stroke"`, `cardBackgroundColor="@color/mobile_glass_card"`) holding `imgRecentThumb`.
  - Middle: `txtRecentFileName` (`15sp`, `sans-serif-bold`, `maxLines="1"`, `ellipsize="end"`, `@color/mobile_card_text_primary`) and `txtRecentFileMeta` (`12sp`, `sans-serif`, `maxLines="1"`, `ellipsize="end"`, `@color/mobile_card_text_secondary`).
  - Right: `18dp × 18dp` `@drawable/ic_chevron_right` tinted `@color/mobile_card_text_secondary`.

### `app/src/main/res/layout/item_home_recent_list_container.xml` — Scrollable RecyclerView container for counts > 10
- **What:** Bounded-height (`420dp`) container with `RecyclerView` (`android:scrollbars="vertical"`, `android:fadeScrollbars="true"`) used inside `layoutCategoryItems` only when `items.size > HOME_RECENTS_INLINE_THRESHOLD`.

### `app/src/main/res/layout/item_home_recent_footer.xml` — Compact "View all" footer row
- **What:** Compact footer row appended at the bottom of `layoutCategoryItems` when `HomeRecentFilesState` is `Ready`, separated by a 1dp `@color/mobile_glass_stroke` hairline divider, with a centered/accented `@string/home_recent_view_all` (`"View all"`) label + chevron and `@color/mobile_glass_ripple` click feedback that launches `RecentFilesActivity`.

### `app/src/main/res/layout/item_home_recent_status.xml` — Compact loading / empty / permission / tracking-disabled state
- **What:** Compact inline status view inflated inside `layoutCategoryItems` when `HomeRecentFilesState` is not `Ready`.
- **Key details:**
  - `progressHomeRecents` (small indeterminate `ProgressBar`, visible in `Loading`).
  - `txtHomeRecentStatusMessage` (`13sp`, `@color/mobile_card_text_secondary`).
  - `btnHomeRecentAction` (`Widget.Material3Expressive.Button.TextButton`, visible in `PermissionRequired` for *"Grant access"* and `TrackingDisabled` for *"Open settings"*).

### `app/src/main/res/layout/dialog_home_recent_count.xml` — `UFMStandard` mobile glass dialog layout
- **What:** Layout for `HomeRecentCountDialog`.
- **Key details:**
  - Root `LinearLayout` with `android:background="@drawable/bg_dialog_glass"`, `padding="24dp"`.
  - Title (`@string/settings_home_recent_count_dialog_title`) + range hint (`@string/settings_home_recent_count_dialog_desc`).
  - Quick-select preset row (`3`, `5`, `10`, `20` compact glass chips/buttons using `@drawable/bg_reindex_option_card`).
  - `TextInputLayout` (`Widget.MaterialComponents.TextInputLayout.OutlinedBox`) + `TextInputEditText` (`inputType="number"`, `maxLength="3"`).
  - Stacked embedded buttons: Primary Save (`@style/Widget.Material3Expressive.Button`, 48dp height, `app:backgroundTint="?attr/colorPrimary"`, 12dp radius) on top, Secondary Cancel (`@style/Widget.Material3Expressive.Button.TextButton`, 44dp height, `@color/mobile_text_secondary`) below.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/recents/HomeRecentFilesStateTest.kt` — Plain JUnit unit tests
- **What:** Unit tests for `resolveHomeRecentFilesState`, `parseHomeRecentsCountInput`, `clampHomeRecentsCount`, `computeHomeRecentsQueryLimit`, and `MainMenuViewModeManager.mergeCategoryOrder`.
- **Key details:** Verifies default-5 and custom-count capping (`1`, `3`, `12`, `200`), invalid input rejection (`""`, `"0"`, `"-5"`, `"201"`, `"abc"`), clamping of out-of-range stored values, state transitions (`TrackingDisabled`, `PermissionRequired`, `Loading`, `Empty`, `Ready`), and `CATEGORY_RECENT_FILES` insertion right after `CATEGORY_STORAGE` in existing saved orders.

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/recents/RecentsSettingsManager.kt` — Add home page toggle & custom count
- **What:** Add `KEY_SHOW_ON_HOME_PAGE = "recents_show_on_home_page"` (default `false`) and `KEY_HOME_PAGE_COUNT = "recents_home_page_count"` (default `5`, clamped `1..200`).
- **Key details:**
  - `fun isShowOnHomePageEnabled(context: Context): Boolean` → default `false`.
  - `fun setShowOnHomePageEnabled(context: Context, enabled: Boolean)`
  - `fun getHomePageCount(context: Context): Int` → reads int (default `HOME_RECENTS_DEFAULT_COUNT = 5`) and clamps via `clampHomeRecentsCount(...)`.
  - `fun setHomePageCount(context: Context, count: Int)` → writes `clampHomeRecentsCount(count)` to `ufm_recents_prefs`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/MainMenuViewModeManager.kt` — Register `CATEGORY_RECENT_FILES`
- **What:** Add new built-in category constant, default order entry, default expanded state, and safe category-order merging/preservation.
- **Key details:**
  - Add `const val CATEGORY_RECENT_FILES = "category_recent_files"` (L17, right after `CATEGORY_STORAGE`).
  - Insert `CATEGORY_RECENT_FILES` right after `CATEGORY_STORAGE` in `DEFAULT_CATEGORY_ORDER` (L159–168).
  - Update `isCategoryExpanded(context, categoryId)` (L107): `val defaultExpanded = (categoryId == CATEGORY_STORAGE || categoryId == CATEGORY_RECENT_FILES)`.
  - Extract pure `fun mergeCategoryOrder(saved: List<String>, defaults: List<String> = DEFAULT_CATEGORY_ORDER): List<String>` used by `loadCategoryOrder` (L169–184) that inserts missing `CATEGORY_RECENT_FILES` immediately after `CATEGORY_STORAGE` (or at index `0` if absent).
  - Add `fun saveCategoryOrderPreservingHidden(context: Context, visibleOrder: List<String>)` so hidden categories retain their saved position when other categories are dragged.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAdapter.kt` — Render & manage `CATEGORY_RECENT_FILES`
- **What:** Integrate `CATEGORY_RECENT_FILES` into Modern Categorized list building, `CategoryGroupViewHolder` binding, drag-and-drop guards, and targeted updates.
- **Key details:**
  - Add properties / callbacks on `StorageAdapter`:
    - `var showHomeRecentFilesCategory: Boolean = false`
    - `var homeRecentFilesState: HomeRecentFilesState = HomeRecentFilesState.Loading`
    - `var homeRecentCoroutineScope: CoroutineScope? = null`
    - `var onHomeRecentFileClick: ((RecentFileItem, View?) -> Unit)? = null`
    - `var onHomeRecentViewAllClick: (() -> Unit)? = null`
    - `var onHomeRecentGrantPermissionClick: (() -> Unit)? = null`
    - `var onHomeRecentOpenSettingsClick: (() -> Unit)? = null`
  - Add `fun updateHomeRecentFilesState(newState: HomeRecentFilesState)`: updates `homeRecentFilesState`; if `viewMode == MODERN_CATEGORIZED && !isTv && showHomeRecentFilesCategory`, locates the `CATEGORY_RECENT_FILES` header index in `items` and calls `notifyItemChanged(idx)`.
  - In `refreshDisplayedList(context)` (L294–348):
    - Register `MainMenuViewModeManager.CATEGORY_RECENT_FILES to Pair(R.string.main_menu_category_recent_files, R.drawable.ic_history)` in `allCategoriesInfo`.
    - Skip `CATEGORY_RECENT_FILES` completely unless `!isTv && showHomeRecentFilesCategory`.
    - Emit `CATEGORY_RECENT_FILES` header even though `groupItems` is empty.
  - In `CategoryGroupViewHolder.bind(item)` (L610–840):
    - Detect `val isHomeRecentsCat = (catId == MainMenuViewModeManager.CATEGORY_RECENT_FILES)`.
    - Set header subtitle / inline count from `homeRecentFilesState`.
    - When `isHomeRecentsCat && item.isCategoryExpanded`:
      - `Ready(items)` with `items.size <= HOME_RECENTS_INLINE_THRESHOLD`: inflate `item_home_recent_file.xml` rows directly in `layoutCategoryItems`, followed by `item_home_recent_footer.xml` (*"View all"*).
      - `Ready(items)` with `items.size > HOME_RECENTS_INLINE_THRESHOLD`: inflate `item_home_recent_list_container.xml` with `HomeRecentFilesListAdapter` so large counts scroll smoothly and recycle views, followed by `item_home_recent_footer.xml` (*"View all"*).
      - Otherwise: inflate `item_home_recent_status.xml` with the matching message/progress/action button.
    - In `cardCategoryGroup.setOnDragListener` (L802) and `layoutCategoryItems.setOnDragListener` (L844), return `false` on `ACTION_DRAG_STARTED` when `isHomeRecentsCat`.
  - In `onDragFinished()` (L425–456): use `MainMenuViewModeManager.saveCategoryOrderPreservingHidden(ctx, newCatOrder)`.
  - In `onViewRecycled()` (L591–608): cancel pending thumbnail loads on child views before `layoutCategoryItems.removeAllViews()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt` — Wire observation, dynamic count, watcher, permission & tap-to-open
- **What:** Connect `RecentsRepository`, `RecentsChangeWatcher`, configured count, permission state, and file-opening logic to `StorageAdapter` on Mobile in Modern Categorized mode.
- **Key details:**
  - Track `private var homeRecentsObservedCount: Int = -1`, `homeRecentsObserveJob: Job? = null`, `homeRecentsRefreshJob: Job? = null`, `homeRecentsWatcher: RecentsChangeWatcher? = null`.
  - Helper `shouldShowHomeRecentFiles()` returns `!isTv && !isAnyPickerMode && MainMenuViewModeManager.loadViewMode(this) == MainMenuViewModeManager.ViewMode.MODERN_CATEGORIZED && RecentsSettingsManager.isShowOnHomePageEnabled(this)`.
  - Helper `syncHomeRecentFilesLifecycle()`:
    - Configures `storageAdapter.showHomeRecentFilesCategory` and callbacks.
    - When disabled / TV / picker / non-Modern Categorized: cancels jobs, stops watcher, resets `homeRecentsObservedCount = -1`.
    - When enabled: reads `val targetCount = RecentsSettingsManager.getHomePageCount(this)`. If `!RecentsSettingsManager.isEnabled(this)` → emits `TrackingDisabled`. Else if `homeRecentsObserveJob?.isActive != true || homeRecentsObservedCount != targetCount`, restarts observation of `RecentsRepository.getInstance(this).observeRecentFiles(limit = computeHomeRecentsQueryLimit(targetCount))`, resolving state via `resolveHomeRecentFilesState(..., maxCount = targetCount)`. Triggers lightweight `refresh(forceFullScan = false)` on `Dispatchers.IO` and starts `RecentsChangeWatcher`.
  - Call `syncHomeRecentFilesLifecycle()` in `onResume()` and `applyViewMode()`; stop watcher and cancel refresh job in `onPause()`.
  - Implement `openHomeRecentFile(item, transitionView)`: verifies real disk/SAF existence on `Dispatchers.IO`; if missing shows `R.string.home_recent_file_missing`, calls `removePath(item.uriOrPath)` and refreshes; if present opens via `FileViewerRouter.openFile` with `Intent.ACTION_VIEW` + `FileProvider` fallback.
  - Implement `onHomeRecentViewAllClick` (launches `RecentFilesActivity`), `onHomeRecentGrantPermissionClick` (existing storage/SAF permission grant flow), and `onHomeRecentOpenSettingsClick` (launches `StorageIndexerActivity`).

### `app/src/main/res/layout/activity_settings.xml` & `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt` — Mobile-only toggle & custom count row
- **What:** Add mobile-only switch row (`cardHomeRecentFiles` + `dividerHomeRecentFiles`) and dependent count row (`cardHomeRecentFilesCount` + `dividerHomeRecentFilesCount`, `visibility="gone"` by default) directly below `cardMainMenuViewMode` in `activity_settings.xml` (omitted from `activity_settings_tv.xml`), and wire both in `SettingsActivity.kt`.
- **Key details:**
  - Guard with `if (!isTv)` before the `originalVisibilities` snapshot at the end of `onCreate()`.
  - When `switchHomeRecentFiles` toggles, update `RecentsSettingsManager.setShowOnHomePageEnabled(this, newState)`, show/hide `cardHomeRecentFilesCount` + `dividerHomeRecentFilesCount`, AND update `originalVisibilities[v] = v.visibility` so Settings Search stays in sync.
  - Tapping `cardHomeRecentFilesCount` opens `HomeRecentCountDialog.show(this, RecentsSettingsManager.getHomePageCount(this)) { newCount -> updateHomeRecentCountSubtitle(newCount) }`.
  - Refresh toggle, dependent row visibility, tracking-off subtitle note, and current count subtitle in `onResume()`.

### `app/src/main/res/layout/activity_storage_indexer.xml` & `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/StorageIndexerActivity.kt` — Mirror toggle & count row inside Recent Files settings (Mobile only)
- **What:** Add mobile-only `rowHomeRecentFilesToggle` (`switchHomeRecentFiles`) and dependent `rowHomeRecentFilesCount` (`txtHomeRecentFilesCountValue`) inside `cardRecents` in `activity_storage_indexer.xml` (omitted from `activity_storage_indexer_tv.xml`).
- **Key details:**
  - Bind only when `!isTv` (`findViewById` returns null on TV), keeping both rows synced with `RecentsSettingsManager` in `onCreate()` and `onResume()`.
  - Tapping `rowHomeRecentFilesCount` opens the same shared `HomeRecentCountDialog`.
  - Dim/annotate when `switchRecents` ("Track Recent Files") is OFF.

### `app/src/main/res/values/strings.xml` — Translatable strings
- **What:** Add all new English string resources (and run `python -u translate_strings.py verify` as the final implementation task).
- **Key details:**
  - `main_menu_category_recent_files` — `"Recent Files"`
  - `settings_home_recent_files_title` — `"Show recent files on home page"`
  - `settings_home_recent_files_subtitle` — `"Display recent files in a dedicated category on the Main Menu (Modern Categorized mode)"`
  - `settings_home_recent_files_tracking_off_note` — `"Requires Track Recent Files to be enabled in Storage Indexer settings"`
  - `settings_home_recent_count_title` — `"Number of recent files"`
  - `settings_home_recent_count_subtitle` — `"Show up to %1$d recent files"` (or singular/plural handled cleanly with `settings_home_recent_count_subtitle_one` / `settings_home_recent_count_subtitle_other` or `%1$d`)
  - `settings_home_recent_count_dialog_title` — `"Recent files to display"`
  - `settings_home_recent_count_dialog_desc` — `"Enter a number between %1$d and %2$d (default: %3$d)"`
  - `settings_home_recent_count_hint` — `"Number of files (1–200)"`
  - `settings_home_recent_count_error` — `"Enter a number between %1$d and %2$d"`
  - `home_recent_empty_message` — `"No recent files yet"`
  - `home_recent_permission_desc` — `"Grant storage access to show your recent files here"`
  - `home_recent_grant_access` — `"Grant access"`
  - `home_recent_tracking_disabled_desc` — `"Recent files tracking is turned off in Settings"`
  - `home_recent_open_settings` — `"Open settings"`
  - `home_recent_file_missing` — `"This file is no longer available"`
  - `home_recent_loading` — `"Loading recent files…"`
  - `home_recent_view_all` — `"View all"`

---

## Data Model
- **SharedPreferences (`ufm_recents_prefs` via `RecentsSettingsManager`):**
  - `recents_show_on_home_page: Boolean` — default `false`. Already included in `SettingsBackupManager` (`ufm_recents_prefs`).
  - `recents_home_page_count: Int` — default `5`, clamped `1..200`. Already included in `SettingsBackupManager` (`ufm_recents_prefs`).
- **SharedPreferences (`ufm_main_menu_prefs` via `MainMenuViewModeManager`):**
  - New built-in category ID `"category_recent_files"` stored in existing `main_menu_category_order` JSON array and `category_expanded_category_recent_files` boolean (default `true`). Already included in `SettingsBackupManager` (`ufm_main_menu_prefs`).
- **Room Database:** No schema changes. Consumes existing `recent_files` table via `RecentsRepository.observeRecentFiles(limit = computeHomeRecentsQueryLimit(maxCount))`.
- **In-Memory UI State (`HomeRecentFilesState`):** `Loading | TrackingDisabled | PermissionRequired | Empty | Ready(items: List<RecentFileItem>)` (capped at `maxCount`).

---

## Dependencies
- No new third-party dependencies required.
- Reuses existing project dependencies and utilities: Coil 3, `LocalThumbnailCacheManager`, `FFmpegThumbnailHelper`, `AudioCoverHelper`, `ApkIconHelper`, `FileTypeIconProvider`, `IconCustomizationManager`, `DefaultIconColorManager`, `RecentsRepository`, `RecentsChangeWatcher`, `AccessTierDetector`, `FileViewerRouter`, and `SettingsBackupManager`.

---

## Test Plan
1. **Automated Unit Tests (`.\gradlew.bat testMobileGoogleDebugUnitTest`):**
   - `HomeRecentFilesStateTest`:
     - `parseHomeRecentsCountInput`: accepts `"1"`, `"5"`, `"42"`, `"200"`, trims whitespace; rejects `""`, `"0"`, `"-1"`, `"201"`, `"abc"`, `"99999"`.
     - `clampHomeRecentsCount` & `computeHomeRecentsQueryLimit`: verifies `1..200` clamping and `minOf(200, count + 15)` query buffer.
     - `resolveHomeRecentFilesState`: verifies `TrackingDisabled`, `PermissionRequired`, `Loading`, `Empty`, and `Ready` capped strictly at default `5` and custom counts (`1`, `3`, `15`, `200`) preserving most-recent-first order.
     - `MainMenuViewModeManager.mergeCategoryOrder(...)`: inserts `CATEGORY_RECENT_FILES` right after `CATEGORY_STORAGE` for existing users with saved custom order, and preserves existing position if already present.
2. **Build Verification (run one variant at a time):**
   - `.\gradlew.bat assembleMobileGoogleDebug` and separately `.\gradlew.bat assembleTvGoogleDebug`.
   - `python -u translate_strings.py verify` after adding new strings to `strings.xml`.
3. **Manual Verification Checklist (maps to Spec Success Criteria):**
   - Fresh install / upgrade: toggle is OFF, count row is hidden, Recent Files category is completely hidden on Main Menu.
   - Enable in Settings (and verify mirror in Storage Indexer settings): count row appears showing default **5**; return to Main Menu → Recent Files category appears immediately below Storage, expanded by default, showing up to 5 recent files with thumbnails and fallback icons.
   - Open custom count dialog → test invalid values (`0`, empty, `201`) show inline error without saving; test preset tap and custom value (e.g., `1`, `8`, `25`) → return to Main Menu and confirm displayed list caps at the exact chosen number and scrolls smoothly even for large counts.
   - Tap a recent file → opens via UFM's standard viewer/opener; delete a file externally and tap → graceful snackbar/toast + item removed/refreshed.
   - Collapse/expand and long-press drag-reorder Recent Files category → persists across app restarts; attempt dragging a regular tile into Recent Files category → rejected cleanly.
   - Switch Main Menu view mode to Classic List, Classic Grid, Custom Canvas → category hides; switch back to Modern Categorized → category reappears in saved position/state.
   - Test with 0 recent files, revoked storage permission, and "Track Recent Files" disabled → compact empty / permission / tracking-disabled states render cleanly and action buttons work.
   - Test Android TV build → neither the Settings toggle, count row, nor the Main Menu category appears anywhere on TV.
   - Test Settings Backup & Restore → both the toggle and custom count transfer accurately.
   - Test Settings Search in Mobile Settings → toggling *Show recent files on home page* and searching/clearing search preserves dependent count row visibility.
   - Test Light Mode, Dark Mode, and Colorblind Palette → all text, icons, cards, dialogs, and dividers remain high-contrast and consistent with `UFMStandard`.

---

## Risks & Mitigations
- **Performance degradation with large custom counts (e.g., 50–200):** Inflating 200 views into a `LinearLayout` would jank the Main Menu → **Mitigation:** Switch to a bounded-height (`420dp`) recycling `RecyclerView` (`HomeRecentFilesListAdapter`, fading vertical scrollbars per `UFMStandard`) automatically when `items.size > 10`, while keeping `<= 10` items (including default `5`) as direct inline rows with zero nested-scroll friction.
- **Category leaking into CustomTileActivity or Picker modes:** Both reuse `StorageAdapter` in `MODERN_CATEGORIZED` mode → **Mitigation:** Explicit `showHomeRecentFilesCategory` boolean defaulting to `false`, enabled only in `StorageBrowserActivity` when `!isTv && !isAnyPickerMode && isShowOnHomePageEnabled`.
- **Existing users seeing Recent Files at the bottom of Main Menu:** `loadCategoryOrder()` appends missing defaults to the end → **Mitigation:** Dedicated `mergeCategoryOrder()` inserts missing `CATEGORY_RECENT_FILES` immediately after `CATEGORY_STORAGE`, and `onDragFinished()` preserves hidden built-in categories.
- **Main-thread jank or `RecentLocalFile.exists()` false-positive on deleted files:** `RecentLocalFile.exists()` always returns `true` → **Mitigation:** All disk existence checks and thumbnail decoding run on `Dispatchers.IO`; tap handler checks real `File(item.uriOrPath).exists()` (or `DocumentFile.fromSingleUri`) before opening.
- **Stale thumbnails or job leaks on RecyclerView recycling:** `onViewRecycled` removes child views → **Mitigation:** `HomeRecentThumbnailLoader` cancels prior jobs/Coil requests per view tag and on recycle (in both `StorageAdapter` and `HomeRecentFilesListAdapter`).
- **Settings Search visibility clobbering:** `SettingsActivity` caches `originalVisibilities` at the end of `onCreate()` → **Mitigation:** Apply initial `isTv` / dependent visibility before the `originalVisibilities` snapshot and update `originalVisibilities[v] = v.visibility` whenever the toggle changes visibility at runtime.
