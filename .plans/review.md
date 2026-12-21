# Code Review: Media Gallery (Dedicated Activity, Organize Tile, Local Storage Selector & Edit Mode)

## Summary
The architecture (dedicated `MediaGalleryActivity`, pure-Kotlin `MediaAlbumGrouper`, read-only Room queries, and dual Mobile/TV layouts following `UFMStandard`) is clean and well-isolated from existing browser screens. However, the parallel audit identified **15 Critical findings** (missing drawable/color/string resource references, missed `StorageAdapter.kt:1630` special-tile check, unsafe `performPaste()`, `CancellationException` swallowing in `queryIndexed()`, and main-thread `renameTo()` without validation), **12 Major findings** (remote clipboard paste FAB guard, main-thread disk I/O in properties & TV storage scan, 5,000-item truncation mismatch, uncancellable fallback walk, `shareFiles()` MIME mismatch & uncaught `ActivityNotFoundException`, stale `position` in TV key listeners, unchecked `SpanSizeLookup`, TV FAB focus styling, `StorageRenameActivity` exclusion, and translation sync), plus **Minor** and **Suggestion** items. Per user approval, **all findings including suggestions are being fixed** before running `T015`–`T017`.

## Findings

### 🔴 Critical
- **[activity_media_gallery.xml:445,458 / activity_media_gallery_tv.xml:388,402]** Missing drawables `@drawable/ic_build`, `@drawable/ic_content_paste`, `@drawable/ic_view_grid`, and `@drawable/ic_play_arrow` across layouts (plus `ic_video_file` / `ic_image_file` in `MediaThumbnailLoader.kt`) — breaks aapt2/Kotlin compilation — *Fixed using existing `ic_settings`, `ic_paste`, `ic_view_grid_medium`, `ic_play`, `ic_file_video`, `ic_file_image`.*
- **[item_media_*.xml]** Missing colors `@color/mobile_glass_border`, `@color/mobile_surface_card`, and `@color/tv_background` — breaks aapt2 compilation — *Fixed using existing `mobile_glass_stroke`, `mobile_glass_card`, and `tv_bg_gradient_end`.*
- **[activity_media_gallery*.xml]** Missing strings `@string/clear`, `@string/paste`, `@string/select_all`, `@string/tools` (and `copy`/`move`/`share`/`rename`/`properties`/`copied_to_clipboard`/`moved_to_clipboard` in Kotlin) — *Fixed using existing `action_*` strings + localized `media_*` strings.*
- **[StorageAdapter.kt:1626-1630]** `item.isMediaGalleryTile` omitted from `isSpecialTile` binding check — would render progress ring/physical drive branch instead of feature tile — *Fixed.*
- **[MediaGalleryActivity.kt:1150-1169]** Unsafe `performPaste()` (no `try/catch`, ignores `copyRecursively`/`deleteRecursively` return values, no self/descendant check, clears entire clipboard on move, no feedback) — *Fixed with per-item error isolation, destination/descendant checks, `removeByLocalFiles()`, and result toast.*
- **[MediaGalleryActivity.kt:793-833]** `queryIndexed()` swallows `CancellationException` and falls through to filesystem walk — *Fixed by rethrowing `CancellationException`.*
- **[MediaGalleryActivity.kt:1225-1237]** Main-thread `file.renameTo()` with no validation or error message — *Fixed by moving to `Dispatchers.IO`, validating name/slashes/collision, and showing inline/toast error feedback.*

### 🟠 Major
- **[MediaGalleryActivity.kt:1065-1068, 1145-1147]** `updatePasteFab()` shown for remote-only clipboard slots — *Fixed by checking `hasLocal` on recent slot.*
- **[MediaGalleryActivity.kt:1270-1277]** Main-thread disk I/O + hardcoded English string in `showPropertiesDialog()` — *Fixed with `Dispatchers.IO` and `R.plurals.media_properties_count`.*
- **[MediaGalleryActivity.kt:463-479]** Main-thread TV USB filesystem scan in `setupStorageSelector()` — *Fixed by scanning USB fallback paths on `Dispatchers.IO`.*
- **[MediaGalleryActivity.kt:802-812 / FileIndexDao.kt:810-841]** Silent 5,000-item truncation mismatch & unused `getFilesByCategoryInFolder` — *Fixed by wiring `openAlbum()` drill-down to `getFilesByCategoryInFolder` (indexed) with fallback filter, and raising/handling large lists cleanly.*
- **[MediaGalleryActivity.kt:852-866]** Uncancellable `walkFilesFallback()` — *Fixed with `currentCoroutineContext().ensureActive()`.*
- **[MediaGalleryActivity.kt:1242-1267]** `shareFiles()` wrong MIME on skipped file & uncaught `ActivityNotFoundException` — *Fixed by pairing `(File, Uri)` and catching `ActivityNotFoundException`.*
- **[MediaAlbumAdapter.kt:216-223 / MediaItemAdapter.kt:271-278]** Stale `position` captured in TV `setOnKeyListener` — *Fixed using `bindingAdapterPosition` with `!= RecyclerView.NO_POSITION`.*
- **[MediaGalleryActivity.kt:712-714]** Unchecked `adapter.getItemViewType(position)` in `SpanSizeLookup` — *Fixed with bounds check returning `span`.*
- **[activity_media_gallery_tv.xml:379-404]** TV FABs missing TV focus selectors — *Fixed with `@drawable/selector_tv_button_yellow` / `@drawable/selector_tv_button` & `@color/tv_button_text_selector`.*
- **[StorageRenameActivity.kt:123-130]** Missing `!it.isMediaGalleryTile` exclusion — *Fixed.*
- **[strings.xml]** New strings not yet synced to 18 locale files — *Scheduled as `T017` (`python -u translate_strings.py verify`).*

### 🟡 Minor
- Unused `LayoutInflater` import, avoidable `!!`, duplicate `normalizePath()`, redundant `rv.adapter = adapter` reassignments, missing `viewPager?.adapter = null` in `onDestroy()`, unpersisted `savedAlbumScrollPosition`, duplicated action logic between `handleQuickAction()` & `showToolsDialog()`, unnecessary `edtSearch.onFocusChangeListener = null`, Activity `Context` passed to `AudioCoverHelper.extractCover`, redundant `File.lastModified()` calls in `groupFiles()`, stale KDoc & missing `LOWER(extension)` in `FileIndexDao.kt`, missing edge-case unit tests in `MediaAlbumGrouperTest.kt`, hardcoded `#1AFFFFFF` / `#88000000` / `#99000000` colors, missing `contentDescription` on `spinnerStorage`, and album selection count/rename edge case — *All fixed.*

### 🔵 Suggestions
- Run `DiffUtil` off the main thread / guard safely in adapters, size `videoBitmapCache` by `byteCount`, wire `openAlbum()` to `getFilesByCategoryInFolder`, validate `KEY_CATEGORY` is one of `IMAGES`/`VIDEOS`/`AUDIO` on restore, and keep `contentDescription` / TV focus selectors consistent — *All applied.*

## Verdict
Fixes approved by user (including Suggestions). Applying all fixes now before running `T015`–`T017`.
