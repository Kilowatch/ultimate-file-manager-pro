# Task List: Media Gallery (Dedicated Activity, Organize Tile, Local Storage Selector & Edit Mode)

## Setup
- [x] [T001] [P] Add localized strings and plurals for Media Gallery in `app/src/main/res/values/strings.xml` (`media_gallery_title`, `media_gallery_subtitle`, `media_tab_albums`, `media_albums_empty`, `media_albums_search_empty`, `media_items_empty_images`, `media_items_empty_videos`, `media_items_empty_audio`, `media_items_search_empty`, `media_search_hint`, `media_all_local_storages`, `media_storage_internal`, `plurals/media_album_photos`, `plurals/media_album_videos`, `plurals/media_album_audio`, `content_desc_media_view_grid`, `content_desc_media_view_list`) — required before layouts and adapters compile.
- [x] [T002] [P] Verify `ViewPager2` dependency is present in `app/build.gradle.kts` / `gradle/libs.versions.toml` and confirm zero overrides exist for `activity_media_gallery*` or new string keys in `app/src/foss/res/` and `app/src/tv/res/`.

## Foundation
- [x] [T003] [P] Add read-only Room queries (`MediaAlbumRow`, `getCategoryAlbums`, `getFilesByCategoryInFolder`, and `getFilesByCategoryAcrossStorages` / single-storage support with recycle-bin exclusion and `includeHidden` flag) to `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/FileIndexDao.kt` using correlated subquery for deterministic newest `coverPath` (no schema migration).
- [x] [T004] [P] Create pure-Kotlin `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaAlbum.kt` (`MediaAlbum`, `MediaListEntry.DayHeader`, `MediaListEntry.Item`, `MediaAlbumGrouper` with `resolveDisplayName`, `groupFiles`, `filterAlbums`, `filterItems`, `groupItemsByDay`) with zero Android framework or `android.util.Log` imports.
- [x] [T005] Create plain-JUnit unit test `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/media/MediaAlbumGrouperTest.kt` covering folder grouping, root-level fallback label, newest `coverPath`, `latestModified DESC` + A–Z tie-break sort, case-insensitive filtering, and day-level grouping boundaries. Verify the test can go red on an inverted expectation before confirming a green pass.
- [ ] [T006] Create reusable item/album/header layout pairs in `app/src/main/res/layout/`:
  - `item_media_album_grid.xml` & `item_media_album_grid_tv.xml`
  - `item_media_album_list.xml` & `item_media_album_list_tv.xml`
  - `item_media_item_list.xml` & `item_media_item_list_tv.xml`
  - `item_media_item_grid.xml` & `item_media_item_grid_tv.xml`
  - `item_media_day_header.xml` & `item_media_day_header_tv.xml`
  Ensure TV layouts follow Focused (yellow fill + dark text/icons), Selected/Checked unfocused (accent tint + 2dp border + white text), and Unfocused (visible frosted glass + white text/icons) standards, respecting `ColorblindPalette`.
- [ ] [T007] Create `app/src/main/res/layout/activity_media_gallery.xml` (Mobile: 56dp `@color/mobile_glass_header` toolbar, 40dp frosted back button, Search & 1-tap List/Grid toggle, `UFMStandard` local storage dropdown, category switcher chips **Images / Videos / Audio**, two underline tabs, `ViewPager2` for swipeable Items & Albums, drill-down `RecyclerView`, selection header, `fabTools`, `FloatingQuickActionBar`, `fabPaste`, loading/empty states, fading vertical scrollbars).
- [ ] [T008] Create `app/src/main/res/layout/activity_media_gallery_tv.xml` (Android TV: 72dp `@color/tv_glass_white_10` header, 48dp `@drawable/selector_tv_icon_btn` buttons, TV storage dropdown `selector_tv_button_yellow`, TV category chips & tab buttons with `selector_tv_button` + `tv_button_text_selector`, direct `recyclerItems` / `recyclerAlbums` / `recyclerDrillDown` without `ViewPager2`, `view_tv_selection_header`, `fabPaste`, loading/empty states, fading vertical scrollbars).

## Feature Implementation
- [ ] [T009] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaAlbumAdapter.kt` supporting Grid & List modes, Coil 3 thumbnails + `LocalThumbnailCacheManager` + `FFmpegThumbnailHelper` + `AudioCoverHelper`, localized plurals, Edit Mode multi-selection state (`isSelectionMode`, `selectedPaths`, `toggleSelection`, `selectAll`, `exitSelectionMode`), and Android TV `ColorblindPalette` focus text/icon tinting with `onTopRowFocusUp`.
- [ ] [T010] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaItemAdapter.kt` supporting `DayHeader` (full-width span in grid), List row (thumbnail, filename, date, file size), Grid tile (rounded thumbnail + video play badge), Coil 3 + thumbnail/audio/video helpers, Edit Mode multi-selection state, and Android TV `ColorblindPalette` focus handling with `onTopRowFocusUp`.
- [ ] [T011] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaGalleryActivity.kt` with:
  - `attachBaseContext` (`LocaleHelper.wrap`) and `EdgeToEdge.enable(this)` + system bar / TV overscan insets.
  - Dual layout switching (`activity_media_gallery` / `activity_media_gallery_tv`).
  - Local storage enumeration (`StorageManager.storageVolumes` + TV USB mount fallback + "All Local Storages" option) and `UFMStandard` dropdown wiring.
  - Indexed Room loading + automatic `Dispatchers.IO` filesystem walk fallback (excluding `.UFM_Recyclebin`, honoring hidden-files setting).
  - Category switcher (**Images**, **Videos**, **Audio**), two-tab sync (Mobile `ViewPager2` swipe; TV direct `RecyclerView` swap), album drill-down with preserved scroll position, contextual header search, and direct 1-tap List ↔ Grid toggle.
  - Full `onSaveInstanceState` / restore for storage, category, tab, layout mode, open album, and search query.
  - Item opening via existing `MediaIntentHelper` / `FileProvider`.
- [ ] [T012] [P] Wire full **Edit Mode** in `MediaGalleryActivity.kt`: long-press / TV Select enters selection mode, contextual selection header (close, count, Select All), disable Mobile `ViewPager2` swipe while selecting, `fabTools` + `FloatingQuickActionBar` + `fabPaste` honoring `ToolbarIconsPreferenceManager`, and local file operations (Copy, Move, Paste, Delete/Recycle Bin, Rename, Batch Rename, Share, Open With, Compress, Vault Encrypt, Favorite, Media Tools, Properties). Refresh both **Items** and **Albums** after every mutating action, and prioritize exiting Edit Mode on Back press.
- [ ] [T013] Register `MediaGalleryActivity` in `app/src/main/AndroidManifest.xml` (`exported="false"`, `configChanges` matching `CategoryFilesActivity`).
- [ ] [T014] Register the single **Media Gallery** Main Menu tile (`media_gallery_tile`, `isMediaGalleryTile = true`) under `MainMenuViewModeManager.CATEGORY_ORGANIZE`:
  - `StorageItem.kt` (`isMediaGalleryTile`, `isHideable`, non-volume check)
  - `TileOrderManager.kt` (`isFeatureTile()`)
  - `StorageAdapter.kt` (feature tile check, `CATEGORY_ORGANIZE`, subtitle)
  - `StorageBrowserActivity.kt` (`buildAllKnownTiles()`, `loadStorageVolumes()`, subtitle, click handler launching `MediaGalleryActivity`, exclude from drive actions)
  - `CustomTileActivity.kt`, `EdgeMenuAdapter.kt`, and `StorageTileActionHandler.kt`

## Polish & Testing
- [ ] [T015] Run unit tests: `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.media.MediaAlbumGrouperTest"` and verify all assertions pass.
- [ ] [T016] Build debug variants one by one to verify compilation across mobile and TV flavors:
  - `./gradlew assembleMobileGoogleDebug`
  - `./gradlew assembleTvGoogleDebug`
- [ ] [T017] Run `python -u translate_strings.py verify` to sync translations for all new string and plural keys.
