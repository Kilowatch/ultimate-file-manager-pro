# Implementation Plan: Media Gallery (Dedicated Activity & Organize Tile)

## Goals
Implement the approved specification in [spec.md](file:///F:/Share/UFM/.plans/spec.md) incorporating all decisions from [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
1. Add a single **Media Gallery** tile (`media_gallery_tile`, `isMediaGalleryTile = true`) under the **Organize** section (`MainMenuViewModeManager.CATEGORY_ORGANIZE`) of the Main Menu, registered across all required UFM tile locations.
2. Create one new dedicated Activity (`MediaGalleryActivity`) with two layouts (`activity_media_gallery.xml` and `activity_media_gallery_tv.xml`), `attachBaseContext`, and `EdgeToEdge.enable(this)`.
3. Inside `MediaGalleryActivity`, allow switching between **Images** (default), **Videos**, and **Audio**, with two tabs:
   - **Items Tab** (labeled **Images** / **Videos** / **Audio**): chronological newest-first list or grid grouped under day-level date headers (e.g., `21/12/26`).
   - **Albums Tab** (**Albums**): folder-based gallery grid (or list) sorted `latestModified DESC` (tie-broken A–Z by folder name), showing rounded cover thumbnail, folder name, and properly pluralized localized item count.
4. Support **horizontal swipe** between **Items** and **Albums** on Mobile (`ViewPager2`), and D-pad tab navigation on Android TV (no swipe conflict).
5. Support **direct 1-tap List ↔ Grid toggle** in the header (icon reflects the alternate layout), contextual **header search**, and **album drill-down** with Back returning to the **Albums** tab at preserved scroll position.
6. Support a **local storage selector** (all mounted local volumes via `StorageManager.storageVolumes` + TV USB mount fallback, with automatic non-indexed filesystem walk fallback when Room has no rows).
7. Support full **Edit Mode** (contextual selection header with count/Select All, `fabTools`, `FloatingQuickActionBar`, `fabPaste`, and all normal local file operations) honoring `ToolbarIconsPreferenceManager` and refreshing both tabs after mutations.
8. Keep `StorageAnalyzerActivity`, `FileBrowserActivity`, `FileBrowserFragment`, `TabbedBrowserActivity`, and Twin Window mode completely untouched.

> **Key Constraints & Verified Facts:**
> - **Zero DB schema migration:** `file_index` already has `folderPath`, `extension`, `lastModified`, `storageId`, and `isDirectory`.
> - **Zero new third-party dependencies:** Reuses Room, Coil 3, `LocalThumbnailCacheManager`, `FFmpegThumbnailHelper`, `AudioCoverHelper`, `ViewPager2` (AndroidX already in project — verify in `build.gradle.kts` / `libs.versions.toml` during tasks), and `ColorblindPalette`.
> - **No new SharedPreferences file needed** unless persisting the user's List/Grid toggle across sessions; if persisted, we reuse the existing `"ufm_prefs"` preferences (already backed up via `SettingsBackupManager`).
> - **Resource flavor sweep verified:** `app/src/foss/res/` and `app/src/tv/res/` contain no overrides for main menu / browser / category layouts or strings.

---

## Architecture Overview

```mermaid
flowchart TD
    MM[StorageBrowserActivity<br/>Organize section: Media Gallery tile] -->|Intent| MGA[MediaGalleryActivity<br/>1 class, 2 layouts]

    MGA --> CAT[Category Switcher<br/>Images · Videos · Audio]
    MGA --> HDR[Header: Back, Title, Search, 1-Tap List/Grid Toggle]
    MGA --> TABS[Two Tabs: Category Tab & Albums]

    TABS -->|Mobile: ViewPager2 swipe<br/>TV: D-pad tab switcher| P1[Items Page<br/>MediaItemAdapter<br/>Day-grouped List/Grid]
    TABS -->|Mobile: ViewPager2 swipe<br/>TV: D-pad tab switcher| P2[Albums Page<br/>MediaAlbumAdapter<br/>Folder Cards Grid/List]

    P2 -->|click album| DRILL[Album Drill-Down Overlay/State<br/>activeAlbumFolderPath != null]
    DRILL -->|Back| P2

    DAO[(FileIndexDao<br/>Room, no migration)] -->|getFilesByCategory / all storages| P1
    DAO -->|getCategoryAlbums| P2
    DAO -->|getFilesByCategoryInFolder| DRILL
    FS[Non-indexed fallback:<br/>Environment/Storage scan] -.-> P1 & P2 & DRILL
```

### Key Architectural Decisions
1. **Dedicated `MediaGalleryActivity`:** Cleanly isolated from `FileBrowserActivity` / `FileBrowserFragment` / `TabbedBrowserActivity` / `StorageAnalyzerActivity` — zero regression risk to existing browsers.
2. **One Activity, Two Layouts + `attachBaseContext` + `EdgeToEdge`:**
   - `activity_media_gallery.xml` (Mobile: 56dp `@color/mobile_glass_header` toolbar, 40dp frosted back button, category chips, underline tab bar, `ViewPager2` hosting the Items and Albums pages, drill-down `RecyclerView`).
   - `activity_media_gallery_tv.xml` (TV: 72dp `@color/tv_glass_white_10` header, 48dp `@drawable/selector_tv_icon_btn` back/search/toggle buttons, TV category chips & tab buttons with `@drawable/selector_tv_button` + `@color/tv_button_text_selector`, two `RecyclerView`s toggled cleanly without `ViewPager2` horizontal swipe trapping D-pad focus).
3. **Room SQL Aggregate + Pure-Kotlin Grouper:**
   - When indexed rows exist in `FileIndexDao`, query `getCategoryAlbums(storageId, filterType)` (or across all primary local `storageId`s) for instant folder aggregation with `COUNT(*)`, `MAX(lastModified)`, and correlated cover path, plus `getFilesByCategory(...)` / `getFilesByCategoryInFolder(...)` for Items & drill-down.
   - If the index has no rows yet (e.g., first launch before indexing finishes), fall back to a coroutine `Dispatchers.IO` filesystem walk of primary local storage via `MediaAlbumGrouper.groupFiles(...)`.
   - `MediaAlbumGrouper` is pure Kotlin with zero `android.util.Log` or Android framework imports so plain-JUnit unit tests run cleanly.
4. **Dedicated Lightweight `MediaItemAdapter`:**
   - Instead of coupling to the 2,700-line `FileAdapter`, use a focused, fast `MediaItemAdapter` supporting:
     - `DayHeader` (date string e.g. `21/12/26`) spanning full width in grid mode
     - List row (thumbnail + filename + date + file size)
     - Grid cell (rounded square thumbnail, optional video play badge)
     - Reuses existing Coil 3, `LocalThumbnailCacheManager`, `FFmpegThumbnailHelper`, and `AudioCoverHelper`.
     - Opens items on tap using the app's existing file/media open intent helper (`FileProvider` / `MediaIntentHelper`).
5. **Single Main Menu Tile Registration (Organize section):**
   - Tile ID: `"media_gallery_tile"`, flag `isMediaGalleryTile: Boolean = false` on `StorageItem`.
   - Categorized under `MainMenuViewModeManager.CATEGORY_ORGANIZE` in `StorageAdapter.kt` (alongside Smart Sort, Bookmark Hub, Storage Analyzer, Recycle Bin).
   - Registered in all required locations (`StorageBrowserActivity.loadStorageVolumes()`, `StorageBrowserActivity.buildAllKnownTiles()`, `TileOrderManager.isFeatureTile()`, `StorageItem.isHideable`, `StorageAdapter.kt`, `CustomTileActivity.kt`, `EdgeMenuAdapter.kt`, `StorageTileActionHandler.kt`, `strings.xml`).
   - Icon: reuse existing drawable (e.g. `R.drawable.ic_photo_video`) so we avoid unnecessary new-icon registration overhead; if a new `ic_media_gallery.xml` is preferred during implementation, register it in all 6–7 icon checklist locations.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaAlbum.kt`
- **What:** Pure-Kotlin models and grouping/filtering helpers (zero `android.util.Log` / Android imports).
- **Key details:**
  - `data class MediaAlbum(val folderPath: String, val folderName: String, val itemCount: Int, val latestModified: Long, val coverPath: String)`
  - `sealed class MediaListEntry`:
    - `data class DayHeader(val dateKey: String, val displayDate: String)`
    - `data class Item(val path: String, val name: String, val size: Long, val lastModified: Long)`
  - `object MediaAlbumGrouper`:
    - `resolveDisplayName(folderPath: String, rootPath: String, rootLabel: String): String`
    - `groupFiles(files: List<File>, rootPath: String, rootLabel: String): List<MediaAlbum>` — groups by parent folder, picks newest `lastModified` as `coverPath`, sorts `latestModified DESC` then `folderName ASC` (case-insensitive).
    - `filterAlbums(albums: List<MediaAlbum>, query: String): List<MediaAlbum>`
    - `filterItems(items: List<MediaListEntry.Item>, query: String): List<MediaListEntry.Item>`
    - `groupItemsByDay(items: List<MediaListEntry.Item>, formatKey: (Long) -> String, formatDisplay: (Long) -> String): List<MediaListEntry>` — sorts newest-first and inserts `DayHeader` before each day group.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaAlbumAdapter.kt`
- **What:** `RecyclerView.Adapter` for folder-based album cards in both **Grid** (default, 3 columns on phone portrait, responsive on tablet/landscape/TV) and **List** modes, on both Mobile and Android TV.
- **Key details:**
  - Reuses Coil 3, `LocalThumbnailCacheManager`, `FFmpegThumbnailHelper` (video frames), and `AudioCoverHelper` (audio cover art / clean placeholder).
  - Localized plurals: `R.plurals.media_album_photos`, `R.plurals.media_album_videos`, `R.plurals.media_album_audio`.
  - On TV: uses `@drawable/selector_tv_card` (grid) or `@drawable/selector_tv_list_item` (list), `focusable = true`, `ColorblindPalette.focusFillText(context)` dark text/icon tinting on focus, crisp white text unfocused.
  - Exposes `onAlbumClick: (MediaAlbum) -> Unit`, `onAlbumLongClick: (MediaAlbum) -> Unit`, selection state (`isSelectionMode`, `selectedPaths: Set<String>`, `selectAll()`, `exitSelectionMode()`, `toggleSelection(folderPath)`), and `onTopRowFocusUp: (() -> Unit)?`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaItemAdapter.kt`
- **What:** `RecyclerView.Adapter` for chronological day-grouped media items in **List** (thumbnail + filename + date + file size) and **Grid** (rounded thumbnail + subtle play badge for videos) modes, for both Mobile and Android TV.
- **Key details:**
  - View types: `TYPE_DAY_HEADER = 0` (spans full width in grid mode), `TYPE_LIST_ITEM = 1`, `TYPE_GRID_ITEM = 2`.
  - Reuses Coil 3, `LocalThumbnailCacheManager`, `FFmpegThumbnailHelper`, `AudioCoverHelper`.
  - On TV: applies `@drawable/selector_tv_list_item` / `@drawable/selector_tv_card` with `ColorblindPalette` focus text tinting; `DayHeader` is non-focusable.
  - Exposes `onItemClick: (MediaListEntry.Item) -> Unit`, `onItemLongClick: (MediaListEntry.Item) -> Unit`, selection state (`isSelectionMode`, `selectedPaths: Set<String>`, `selectAll()`, `exitSelectionMode()`, `toggleSelection(path)`), and `onTopRowFocusUp: (() -> Unit)?`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaGalleryActivity.kt`
- **What:** Single dedicated Activity class hosting the entire **Media Gallery** experience (Mobile + Android TV).
- **Key details:**
  - Overrides `attachBaseContext(newBase)` calling `LocaleHelper.wrap(newBase)` (matching `CategoryFilesActivity.kt` L54–56).
  - Calls `ThemeHelper.applyTheme(this)` and `EdgeToEdge.enable(this)` before `setContentView(...)`, switching between `R.layout.activity_media_gallery` and `R.layout.activity_media_gallery_tv` via `DeviceUtils.isTvDevice(this)`, and applies `WindowInsetsCompat.Type.systemBars()` padding (plus TV overscan margin).
  - State preserved in `onSaveInstanceState`:
    - `selectedStoragePath: String` (default: primary local storage root; populated from `StorageManager.storageVolumes` + TV USB fallback paths matching `StorageBrowserActivity`)
    - `activeCategory` (`IMAGES` default, `VIDEOS`, `AUDIO`)
    - `activeTab` (`0` = Items, `1` = Albums)
    - `isGridMode` (`Boolean`: defaults `false` on Items list, `true` on Albums grid — toggled directly with 1 tap)
    - `activeAlbumFolderPath: String?` & `activeAlbumFolderName: String?`
    - `searchQuery: String` & `isSearchVisible: Boolean`
  - **Local Storage Selector:** Dropdown/glass selector card (following `UFMStandard`: Mobile `bg_reindex_option_card` + `popupBackground="@drawable/bg_dropdown_glass"` + `item_dropdown_popup`; TV `selector_tv_button_yellow` + `popupBackground="@color/tv_dialog_background"` + `item_tv_spinner_dropdown`) listing all mounted local storages (Internal Storage, SD card, USB OTG drives). Changing selection reloads both tabs immediately using `FileIndexDao` if indexed or a `Dispatchers.IO` filesystem walk fallback if unindexed.
  - **Full Edit Mode (`layoutHeaderSelection` / `view_tv_selection_header`, `fabTools`, `FloatingQuickActionBar`, `fabPaste`):**
    - Long-press (or TV Select/Menu action) enters selection mode on Items, Albums, or opened Album.
    - While in Edit Mode on Mobile, disables `ViewPager2` horizontal swipe (`viewPager.isUserInputEnabled = false`) so selection never triggers tab switches.
    - Binds `FloatingQuickActionBar` and `fabTools` using the exact same `ToolbarIconsPreferenceManager` visibility keys and local file action executors used by `FileBrowserActivity` (Copy, Move, Paste, Delete/Recycle Bin, Rename, Batch Rename, Share, Open With, Compress, Vault Encrypt, Favorite, Media Tools, Properties).
    - On the **Albums** tab, selecting album(s) resolves to the containing folder(s) / matching category files inside them for batch operations.
    - Every mutating action triggers an in-place refresh of `albumsCache` and current items list (updating counts, cover thumbnails, and removing empty albums).
  - **Mobile `ViewPager2`:** Lightweight internal `RecyclerView.Adapter` supplying 2 pages (Items `RecyclerView` and Albums `RecyclerView`), synced bi-directionally with the two tab buttons (`tabMediaItems`, `tabMediaAlbums`). Disabled/hidden during album drill-down (`drillDownContainer` visible).
  - **Android TV:** Uses the two `RecyclerView`s directly without `ViewPager2` so D-pad Left/Right moves cleanly across grid columns and D-pad Up from row 0 returns focus to the active tab button.
  - **Header 1-tap View Toggle (`btnViewToggle`):** Immediately flips List ↔ Grid for the active view (Items, Albums, or open Album) and updates icon (`ic_view_grid` when in list, `ic_view_list` when in grid) + content description.
  - **Search (`btnSearchToggle` / `layoutSearchRow` / `edtSearch`):** Live-filters Items by filename on Tab 1, Albums by folder name on Tab 2, or opened album items by filename in drill-down.
  - **Back handling (`onBackPressedDispatcher`):**
    1. If Edit Mode is active → exit Edit Mode.
    2. Else if `activeAlbumFolderPath != null` → close drill-down, restore tab bar, title, and **Albums** tab at saved scroll position.
    3. Else if `isSearchVisible || searchQuery.isNotEmpty()` → close/clear search.
    4. Else → `finish()`.
  - **Opening items:** Uses existing `MediaIntentHelper` / `FileProvider` flow (same as `CategoryFilesActivity`).
  - **Data loading:** Coroutine on `lifecycleScope` (`Dispatchers.IO`):
    - Checks `FileIndexDao` for indexed local storage rows; loads items via `getFilesByCategory(...)` / `getFilesByCategoryInFolder(...)` and albums via `getCategoryAlbums(...)`.
    - Falls back to local storage directory walk (excluding `.UFM_Recyclebin`, honoring hidden-files preference) if index is empty.
    - Never re-scans storage when switching between Items and Albums tabs.

### Layouts (Mobile & TV Pairs)
- `app/src/main/res/layout/activity_media_gallery.xml` — Mobile layout (56dp `@color/mobile_glass_header` toolbar, 40dp frosted back button, Search & 1-tap List/Grid toggle, search row, category selector chips **Images / Videos / Audio**, two underline tabs, `ViewPager2` for swipeable Items & Albums, drill-down `RecyclerView`, loading/empty states, fading vertical scrollbars).
- `app/src/main/res/layout/activity_media_gallery_tv.xml` — TV layout (72dp `@color/tv_glass_white_10` header, 48dp `@drawable/selector_tv_icon_btn` buttons, category chips & tab buttons using `@drawable/selector_tv_button` + `@color/tv_button_text_selector` with visible selected-unfocused & yellow focused states, direct `recyclerItems` / `recyclerAlbums` / `recyclerDrillDown` containers with `scrollbars="vertical"` and `fadeScrollbars="true"`).
- `app/src/main/res/layout/item_media_album_grid.xml` & `item_media_album_grid_tv.xml` — Rounded square cover thumbnail, single-line ellipsized folder name, localized count.
- `app/src/main/res/layout/item_media_album_list.xml` & `item_media_album_list_tv.xml` — List row thumbnail, folder name, count, chevron.
- `app/src/main/res/layout/item_media_item_list.xml` & `item_media_item_list_tv.xml` — Chronological item row (thumbnail, filename, date, file size).
- `app/src/main/res/layout/item_media_item_grid.xml` & `item_media_item_grid_tv.xml` — Rounded square item tile with optional play badge for Videos.
- `app/src/main/res/layout/item_media_day_header.xml` & `item_media_day_header_tv.xml` — Minimal day-level section header (`21/12/26`).

### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/media/MediaAlbumGrouperTest.kt`
- **What:** Plain-JUnit unit tests verifying:
  - `groupFiles` groups by parent directory, uses `rootLabel` for root-level files, selects newest `lastModified` as `coverPath`, sorts `latestModified DESC` with alphabetical A–Z tie-break.
  - `filterAlbums` and `filterItems` perform case-insensitive substring matching and return full list for blank query.
  - `groupItemsByDay` sorts newest-first and inserts `DayHeader` boundaries correctly.

---

## Files to Modify

### `app/src/main/AndroidManifest.xml`
- **What:** Register `MediaGalleryActivity` (matching `CategoryFilesActivity` attributes: `exported="false"`, `configChanges` for orientation/screenSize).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/FileIndexDao.kt`
- **What:** Add read-only Room queries (zero schema migration) supporting category listing, folder-based album aggregation, and album drill-down:
  - `data class MediaAlbumRow(val folderPath: String, val itemCount: Int, val latestModified: Long, val coverPath: String)`
  - `suspend fun getCategoryAlbums(storageId: String, filterType: Int, includeHidden: Boolean): List<MediaAlbumRow>` — groups by `folderPath`, excludes `.UFM_Recyclebin`, optionally excludes hidden dot-segments (`'/%/.%'` / `'.%'`), returns `COUNT(*)`, `MAX(lastModified)`, and correlated newest `path` as `coverPath`, ordered by `latestModified DESC, folderPath ASC`.
  - `suspend fun getFilesByCategoryInFolder(storageId: String, filterType: Int, folderPath: String, limit: Int, offset: Int): List<FileIndex>` — newest-first items in a single album folder.

### Main Menu Tile Registration (Organize Section)
1. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageItem.kt`**
   - Add `val isMediaGalleryTile: Boolean = false` and include it in `isHideable` (around L111–112) and the non-volume check (around L126–128).
2. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileOrderManager.kt`**
   - Add `item.isMediaGalleryTile` to `isFeatureTile()` (around L47–49).
3. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAdapter.kt`**
   - Add `item.isMediaGalleryTile` to the feature-tile check (L141–143), assign it to `MainMenuViewModeManager.CATEGORY_ORGANIZE` (L158–160), and add its subtitle mapping (L1852–1867).
4. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`**
   - Add `media_gallery_tile` to `buildAllKnownTiles()` (around L597–600) and `loadStorageVolumes()` (around L5481–5509).
   - Add subtitle case (around L2764–2766) and click handler launching `Intent(this, MediaGalleryActivity::class.java)` (around L3066–3135).
   - Exclude from standard drive actions (L2921).
5. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/CustomTileActivity.kt`** & **`EdgeMenuAdapter.kt`** & **`StorageTileActionHandler.kt`**
   - Add `item.isMediaGalleryTile` subtitle/launch handling so custom tiles and edge menu support the tile seamlessly.

### `app/src/main/res/values/strings.xml`
- **What:** Add translatable strings and plurals (no hardcoded English strings in Kotlin):
  - `media_gallery_title` — `"Media Gallery"`
  - `media_gallery_subtitle` — `"Photos, videos & audio by date or album"`
  - `media_tab_albums` — `"Albums"`
  - `media_albums_empty` — `"No albums found"`
  - `media_albums_search_empty` — `"No albums match your search"`
  - `media_items_empty_images` / `media_items_empty_videos` / `media_items_empty_audio`
  - `media_items_search_empty` — `"No items match your search"`
  - `media_search_hint` — `"Search files or albums"`
  - `plurals/media_album_photos` — `one`: `"%d photo"`, `other`: `"%d photos"`
  - `plurals/media_album_videos` — `one`: `"%d video"`, `other`: `"%d videos"`
  - `plurals/media_album_audio` — `one`: `"%d audio file"`, `other`: `"%d audio files"`
  - `content_desc_media_view_grid`, `content_desc_media_view_list`
- **Post-change rule:** Final implementation task runs `python -u translate_strings.py verify`.

---

## Data Model
No Room database schema change (`version` unchanged).

| Type | Location | Fields |
|------|----------|--------|
| `MediaAlbum` | `storage/media/MediaAlbum.kt` | `folderPath: String`, `folderName: String`, `itemCount: Int`, `latestModified: Long`, `coverPath: String` |
| `MediaListEntry.DayHeader` | `storage/media/MediaAlbum.kt` | `dateKey: String`, `displayDate: String` |
| `MediaListEntry.Item` | `storage/media/MediaAlbum.kt` | `path: String`, `name: String`, `size: Long`, `lastModified: Long` |
| `MediaAlbumRow` | `indexing/FileIndexDao.kt` | `folderPath: String`, `itemCount: Int`, `latestModified: Long`, `coverPath: String` |

---

## Dependencies
No new third-party dependencies required. Reuses existing Room, Coil 3, `LocalThumbnailCacheManager`, `FFmpegThumbnailHelper`, `AudioCoverHelper`, `ColorblindPalette`, `ViewPager2`, and Material 3 components.

---

## Test Plan
- **Unit Tests (`MediaAlbumGrouperTest`):**
  - Folder grouping, root-level fallback name, `coverPath` picks newest `lastModified`, `latestModified DESC` + A–Z tie-break ordering.
  - Case-insensitive search filtering for both albums and items.
  - Day-level grouping headers inserted cleanly newest-first.
- **On-Device Manual Verification (Mobile & Android TV):**
  - Verify **Media Gallery** tile appears under **Organize** on the Main Menu, is hideable/reorderable, and works inside a custom tile.
  - Verify **Images**, **Videos**, and **Audio** category switcher updates both tabs accurately.
  - Verify **Items** tab day headers (`21/12/26`, etc.), list metadata (thumbnail, name, date, size), and grid layout.
  - Verify **Albums** tab cover thumbnails, ellipsized folder names, `latestModified DESC` sorting, and singular/plural counts.
  - Verify mobile horizontal swipe between **Items** and **Albums**.
  - Verify album drill-down opens filtered items and Back returns to **Albums** at preserved scroll position.
  - Verify 1-tap List ↔ Grid toggle updates layout and icon immediately on both tabs and inside drill-down.
  - Verify search filters items on Tab 1, albums on Tab 2, and items inside an opened album.
  - Verify Android TV Focused (yellow highlight + dark text/icons), Selected/Checked unfocused (active category & active tab clearly highlighted), and Unfocused (frosted glass + crisp white text/icons) compliance, including with Colorblind Palette enabled.
  - Verify `StorageAnalyzerActivity`, `FileBrowserActivity`, `FileBrowserFragment`, `TabbedBrowserActivity`, and Twin Window mode are completely unaffected.

---

## Risks & Mitigations
- **SQL `GROUP BY` cover-path ambiguity in SQLite:** Use a correlated subquery `(SELECT path FROM file_index f2 WHERE ... AND f2.folderPath = f1.folderPath ORDER BY f2.lastModified DESC LIMIT 1)` for `coverPath` so the cover thumbnail is deterministically the newest item in each album.
- **Hidden files / `.nomedia` consistency:** Respect the app's existing hidden-files preference in both the indexed query and the non-indexed fallback walk.
- **Empty index on fresh install:** Gracefully fall back to a `Dispatchers.IO` filesystem walk (excluding `.UFM_Recyclebin`) when Room returns zero indexed rows for local storage.
- **Android TV `ViewPager2` focus trap:** Avoid `ViewPager2` in `activity_media_gallery_tv.xml` altogether; use direct `RecyclerView` visibility swapping with explicit focus-up handoff to the tab bar.
- **Translation drift:** Run `python -u translate_strings.py verify` as the final implementation task.
