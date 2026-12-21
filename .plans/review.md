# Code Review: Media Gallery Fixes (Round 2)

## Summary
Parallel review of the updated Media Gallery Kotlin files (`MediaGalleryActivity.kt`, `MediaAlbumAdapter.kt`, `MediaItemAdapter.kt`) and XML layouts (`activity_media_gallery.xml`, `activity_media_gallery_tv.xml`) found 5 Critical issues, 5 Major issues, and several Minor/Suggestion improvements. **All findings have been fixed immediately.**

## Findings & Fixes Applied

### 🔴 Critical
- **[activity_media_gallery.xml:10-143 / MediaGalleryActivity.kt:1155]** Mobile `layoutHeaderNormal` used `View.INVISIBLE` inside a vertical `LinearLayout`, doubling the header height to 112dp in Edit Mode — *Fixed: changed to `View.GONE`.*
- **[MediaGalleryActivity.kt:888-890, 1000-1006]** `IndexingRepository.resolveStorageForPath()` aliases `/mnt/media_rw` and `/mnt/usb` paths to `"internal"` — *Fixed: added `resolveIndexedStorageId()` that only queries Room for primary internal or `/storage/<UUID>` paths; USB mounts fall back cleanly to filesystem walk.*
- **[MediaGalleryActivity.kt:1285, 1355, 1435]** Delete / Paste / Rename inside album drill-down didn't refresh `drillDownItemsCache` — *Fixed: extracted `reloadAlbumDrillDown()` and called it from `loadMediaForCurrentSelection()` whenever `activeAlbumFolderPath != null`.*
- **[MediaGalleryActivity.kt:235, 254]** Restored `activeTab` didn't sync `ViewPager2` page after rotation — *Fixed: call `viewPager?.setCurrentItem(activeTab, false)` on restore.*
- **[MediaGalleryActivity.kt:264-270]** Race condition restoring open album in `onCreate()` against empty `allItemsCache` — *Fixed: restore album inside `loadMediaForCurrentSelection(onComplete = { ... })`.*

### 🟠 Major
- **[MediaGalleryActivity.kt:874-876]** Unconditional `forceRefresh()` after `DiffUtil` `submitList()` — *Fixed: only call `forceRefresh()` when `filterType` actually changed.*
- **[MediaGalleryActivity.kt:780-815]** `toggleGridList()` kept recycled ViewHolders with old view type — *Fixed: call `rv.recycledViewPool.clear()` + `adapter.forceRefresh()` when `isGridMode` changes.*
- **[MediaGalleryActivity.kt:1216-1230]** `ACTION_SELECT_ALL` blocked when `files.isEmpty()` — *Fixed: handle `ACTION_SELECT_ALL` before the empty check.*
- **[MediaGalleryActivity.kt:1151-1196]** Edit Mode parity gaps (`btnSelectAll` toggle, `selection_prompt_select_item` zero-count text, `selectedCount` consistency) — *Fixed: full toggle between Select All / Deselect All (`ic_select_all` / `ic_deselect_all`), zero-count prompt, and consistent `count`.*
- **[activity_media_gallery_tv.xml:306, 320]** Light-mode contrast defect on TV scanning overlay (`bg_dialog_glass` is dark `#F81A1D27` on `television`) — *Fixed: set text color to `@android:color/white`.*
- **[MediaGalleryActivity.kt:840, 1038]** `drillDownJob` not cancelled in `closeAlbum()` / `loadMediaForCurrentSelection()` — *Fixed.*

### 🟡 Minor & 🔵 Suggestions
- Removed unused `Formatter` import, passed immutable `HashSet(seenPaths)` snapshot to TV USB IO scan, fixed `isInFirstItemRow()` per-day header handling in `MediaItemAdapter.kt`, switched rename icon to `R.drawable.ic_rename`, added TV focus selectors to rename dialog buttons, guarded `file.parentFile == null` and case-only renames, added `singleLine`/`ellipsize` to `txtSelectionCount`, `clickable`/`focusable` on header icons, `importantForAutofill="no"` on `edtSearch`, `accessibilityLiveRegion="polite"` and `elevation="16dp"` on scanning overlay, and explicit `colorPrimary`/`colorOnPrimary` + `layout_goneMarginBottom` on Mobile `fabPaste`.

## Verdict
Clean — all findings fixed. Re-verifying with `assembleMobileGoogleDebug`.
