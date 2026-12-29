# Implementation Plan: Usability, UI Consistency & Navigation Polish Pack (6 Enhancements)

## Goals
Implement all six enhancements specified in `.plans/spec.md` across Mobile and Android TV (Google Play, Amazon Appstore, and FOSS / F-Droid flavours) with zero new third-party dependencies:
1. **Storage Indexer Manual Refresh (`FR-01`–`FR-03`)**: Race-free **"Refresh Index"** on `StorageIndexDetailActivity` and **"Index Now / Refresh Index"** storage-picker dialog (**All Storages** or any individual available storage) on `StorageIndexerActivity` (Mobile & TV) with live progress and stale-record pruning.
2. **Tool Shortcuts on Main Menu (`FR-04`–`FR-07`)**: Pin/unpin any of the 40 Tools Hub tools (39 on TV, excluding `util_scanner`) as first-class Main Menu tiles across all 5 Main Menu layouts, Custom Tiles, Edge Menu, and Settings Backup/Restore.
3. **F-Droid Rating Placeholder (`FR-08`–`FR-09`)**: Replace the broken 404 F-Droid link on FOSS builds with a `BuildConfig.FDROID_RATING_ENABLED = false` placeholder across `ReviewHelper`, `RateUsActivity`, and `ReviewUiHelper`.
4. **Settings Accessibility (`FR-10`–`FR-11`)**: Add an **About & Support** section in `SettingsActivity` (Mobile & TV) exposing About, Fuel the Developer, Report Bugs (direct form launch), Help & Support, Rate Us, and Legal & Policies.
5. **UI Toggle Consistency (`FR-12`–`FR-15`)**: Standardize all **50** boolean option checkboxes, **134** `SwitchMaterial`, and **4** `SwitchCompat` instances onto Material 3 **`MaterialSwitch`** with verified Kotlin bindings and UFMStandard TV focusable rows, while preserving all **92** legitimate multi-select and legal consent checkboxes.
6. **Icon Tooltips on Long-Press (`FR-16`–`FR-19`)**: Create a centralized `IconTooltipHelper` wired globally via `UfmApplication` (162 Activities + 40 DialogFragments/BottomSheets + RecyclerView inline icon buttons) with strict long-click/drag conflict protection and full XML `contentDescription` accessibility/localization cleanup.

---

## Architecture Overview

### Parallel Execution & Coordination Strategy
To prevent file-merge conflicts across the 6 tracks when executed via parallel subagents in `/implement`, work is organized into **3 waves**:
- **Wave 0 (Setup & Foundation):** `app/build.gradle.kts` (`FDROID_RATING_ENABLED`), `strings.xml` (main + FOSS + Polish cleanup).
- **Wave 1 (Independent Parallel Tracks):**
  - **Track A** — Storage Indexer Refresh (indexing engine + `StorageIndexerActivity` + `StorageIndexDetailActivity`).
  - **Track B** — Tool Shortcuts (`ToolLauncher`, `ToolPreferencesManager`, `ToolsHub*`, `MainMenuViewModeManager`, `StorageItem`, `StorageBrowserActivity`, `StorageAdapter`, `TileOrderManager`, `CustomTileActivity`, `StorageTileActionHandler`).
  - **Track C** — F-Droid Placeholder & Settings Accessibility (`foss/ReviewHelper`, `foss/RateUsActivity`, `ReviewUiHelper`, `SupportActivity`, `SettingsActivity`, `activity_settings[_tv].xml`).
  - **Track E** — UI Consistency Part B (non-activity XML dialogs/sheets/items + 6 programmatic Kotlin files).
- **Wave 2 (Dependent / Coordinating Tracks):**
  - **Track D** — UI Consistency Part A (activity XMLs + Kotlin bindings, running after Track C finishes `activity_settings[_tv].xml` and `SupportActivity.kt`).
  - **Track F** — Icon Tooltips (`IconTooltipHelper`, `UfmApplication`, dynamic tooltip sites, and XML accessibility cleanup, running after Track B finishes `StorageBrowserActivity.kt` and Track C/D finish `activity_settings.xml`).
- **Wave 3 (Final Verification):** Unit tests, `assembleMobileGoogleDebug`, `assembleMobileFossDebug`, and `python -u translate_strings.py verify`.

### Key Architectural Decisions
1. **Race-Free Index Refresh (Track A):**
   - `FileIndexingService.clearIndexForStorage()` runs an async delete on `serviceScope`, so calling it immediately before `startFirstTimeIndex()` races.
   - Instead, add `FileIndexingService.startManualRefresh(storageId, storagePath, storageType)` which runs a single serialized coroutine job per `storageId`: `firstTimeFullIndex(...)` (upserts all current files with `OnConflictStrategy.REPLACE` while streaming progress) followed by `reconcileDeletedEntries(storageId, storagePath)` (prunes stale DB rows whose files no longer exist), then updates `markStorageAsFullyIndexed(storageId)` and `saveLastIndexedAt(storageId)`.
   - Include `reconcilingStorages.contains(storageId)` inside `IndexingRepository.isIndexing(storageId)` so manual refresh never collides with startup or WorkManager reconciliation.
2. **Single-Source Tool Launching & Zero-Schema-Bump Backup (Track B):**
   - Extract `ToolsHubActivity.launchTool()` into `tools/common/ToolLauncher.kt` (`buildIntent` + `launch`), eliminating any duplicated 40-tool `when` dispatch.
   - Store `pinned_tool_ids` as a JSON array inside existing `ToolPreferencesManager.PREFS_NAME` (`tools_hub_prefs`), which is **already registered** in `SettingsBackupManager.kt:346,786` — zero backup schema bump and automatic export/import support.
   - Reuse existing `R.drawable.ic_canvas_pin` (zero new `ic_*.xml` drawables needed).
3. **Flavor-Consistent Placeholder Flag (Track C):**
   - Add `buildConfigField("Boolean", "FDROID_RATING_ENABLED", "false")` to all three `store` product flavors (`google`, `amazon`, `foss`) in `app/build.gradle.kts:215-252`, mirroring `AMAZON_RATING_ENABLED` so flipping one flag enables F-Droid rating once published.
   - Reuse existing drawables (`ic_about`, `ic_coffee`, `ic_bug_report`, `ic_support`, `ic_star`, `ic_policy`) in Settings' new `layoutSectionAboutSupport` section.
4. **Material 3 `MaterialSwitch` Standard + TV Focusable-Row Pattern (Tracks D & E):**
   - Standardize all boolean option controls onto `com.google.android.material.materialswitch.MaterialSwitch` (matching `Theme.Material3Expressive.DayNight.NoActionBar` / `Theme.Material3.DayNight.NoActionBar`).
   - Update Kotlin `findViewById` types to `MaterialSwitch` (or `CompoundButton` where shared across layouts) to guarantee zero `ClassCastException`s.
   - On Android TV, wrap every switch in a focusable parent row (`selector_tv_button` / `attachTvSettingsRowFocus`) with `android:focusable="false"` and `android:clickable="false"` on the switch itself, toggled via the parent row's click listener.
   - **Zero-Clipping Layout Rule:** Because `MaterialSwitch` (`~52dp` wide, `48dp` min touch height) is larger than `CheckBox`, every converted toggle row MUST use a clean horizontal `LinearLayout` (`MATCH_PARENT`, `WRAP_CONTENT`, `gravity="center_vertical"`) with the label `TextView` at `layout_width="0dp" layout_weight="1" layout_marginEnd="12dp"` (allowing multi-line wrap, no forced `singleLine="true"`) and `MaterialSwitch` at `layout_width="wrap_content" layout_height="wrap_content"` with no restrictive `maxWidth`/`maxHeight` or `clipChildren` clipping the thumb/track. Compact inline checkboxes like `chkTargetUnitMb` (next to `editTargetSize` in `activity_image_compress[_tv].xml`) and all 6 programmatic Kotlin toggles must be placed on their own clean unclipped row or given full unclipped width so neither text nor toggle is ever cut off.
5. **Zero-Boilerplate Global Tooltip Attachment — Mobile Only (Track F):**
   - Because `minSdk = 26`, native `View.setTooltipText` (via `TooltipCompat.setTooltipText`) is universally supported.
   - Gate `IconTooltipHelper` to **Mobile devices only** (`if (DeviceUtils.isTvDevice(context)) return`) so holding OK slightly too long on an Android TV remote never suppresses a click.
   - Hook `IconTooltipHelper.attachTooltips(decorView)` inside `UfmApplication.onActivityCreated`'s `mainHandler.post` (unconditionally on mobile, outside `if (shouldPaintRoot)`) and attach `FragmentLifecycleCallbacks.onFragmentViewCreated` on every `FragmentActivity`.
   - Enforce strict safety invariants in `IconTooltipHelper`:
     - Only attach when `view.isClickable && !view.isLongClickable && view.tooltipText == null` and `view.contentDescription` is non-blank.
     - Only target icon-only views: `ImageButton`, `FloatingActionButton`, `Button`/`MaterialButton` with `text.isNullOrBlank()`, clickable `ImageView`, or clickable single-`ImageView` `FrameLayout` wrappers.
     - Skip `0dp` `GONE` compat stubs and explicit `excludeIds` (`R.id.dividerHandle`).
     - For `RecyclerView`s, attach a tagged-once `OnChildAttachStateChangeListener` that traverses **children inside** each attached item view (never the item root itself!) so inline icon buttons get tooltips without interfering with row long-press multi-select or tab drag.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolLauncher.kt`
- **What:** Centralized launcher for all 40 Tools Hub tools (`ToolCatalog`).
- **Key details:**
  - `fun buildIntent(context: Context, toolId: String, preselectedPaths: ArrayList<String> = arrayListOf()): Intent?`
  - `fun launch(context: Context, toolId: String, preselectedPaths: ArrayList<String> = arrayListOf()): Boolean` — calls `ToolPreferencesManager.recordToolUsed(context, toolId)`, displays the TV mobile-optimized toast for `ToolIds.IMG_REMOVE_LOCATION`, and starts the Activity.
  - Pure `toolId -> Intent` routing extracted verbatim from `ToolsHubActivity.kt:336-429`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/IconTooltipHelper.kt`
- **What:** Centralized, non-destructive long-press tooltip utility for all icon-only buttons.
- **Key details:**
  - `fun attachTooltips(root: View?, excludeIds: Set<Int> = DEFAULT_EXCLUDED_IDS)` — single-pass traversal attaching `TooltipCompat.setTooltipText(view, label)` to qualifying icon-only clickable views, plus installing a tagged-once `RecyclerView.OnChildAttachStateChangeListener` for inline item icon buttons (skipping item root views).
  - `fun View.setAccessibleTooltip(text: CharSequence?)` — extension function that sets `this.contentDescription = text` and, if `!this.isLongClickable`, calls `TooltipCompat.setTooltipText(this, text)` (used at all dynamic label sites).
  - `DEFAULT_EXCLUDED_IDS = setOf(R.id.dividerHandle)` — protects touch-drag views whose `isLongClickable` is `false`.
  - Pure helper predicate `internal fun isQualifyingIconControl(...)` testable in JVM unit tests.

### Unit Test Files to Create
- `app/src/test/java/za/kilowatch/ultimatefilemanager/tools/common/ToolPinningLogicTest.kt` — pure-Kotlin tests for pin/unpin ordering, deduplication, tile ID prefix/parsing (`tool_shortcut_*`), and `TileOrderManager.isFeatureTile` / `StorageItem.isHideable` / `isActualStorage`.
- `app/src/test/java/za/kilowatch/ultimatefilemanager/ui/IconTooltipHelperTest.kt` — unit tests for icon-only qualification rules & exclusion logic.

---

## Files to Modify

### Setup & Foundation
- `app/build.gradle.kts:215-252` — Add `buildConfigField("Boolean", "FDROID_RATING_ENABLED", "false")` to `google`, `amazon`, and `foss` flavors.
- `app/src/main/res/values/strings.xml` — Add new string resources for Storage Indexer Refresh, Tool Shortcuts, Settings About & Support section, and missing/extracted `contentDescription` labels (all new keys; no existing English keys modified in `main`).
- `app/src/foss/res/values/strings.xml:19-21` — Add `rating_unavailable_fdroid_msg`; if any existing FOSS rating key is updated, delete that key from `app/src/foss/res/values-pl/strings.xml:19-21`.

### Track A — Storage Indexer Manual Refresh
- `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/FileIndexingService.kt:146-180, 510`
  - Add `startManualRefresh(storageId: String, storagePath: String, storageType: String)`: runs `firstTimeFullIndex(...)` followed by `reconcileDeletedEntries(storageId, storagePath)` inside a single `activeIndexingJobs[storageId]` coroutine, then marks indexed, saves `lastIndexedAt`, and calls `notifyIndexingCompleted(storageId, actualCount)`.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/IndexingRepository.kt:55, 364`
  - Update `isIndexing(storageId: String)` to return `service.isIndexing(storageId) || reconcilingStorages.contains(storageId)`.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/IndexingManager.kt:38-95`
  - Add `startManualRefresh(storageId, storagePath, storageType, onProgress, onComplete, onError)` (bypassing `hasUserDeclinedIndexing` since the user explicitly tapped Refresh) and wire listener to `FileIndexingService.startManualRefresh(...)`.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/StorageIndexDetailActivity.kt:38-175` + `activity_storage_index_detail.xml` + `activity_storage_index_detail_tv.xml`
  - Add `cardRefreshIndex` ("Refresh Index" / `R.drawable.ic_refresh`) above `cardDeleteRecords` in the Maintenance card (Mobile & TV, with standard TV focus row).
  - On click: check `IndexingRepository.isIndexing(storageId)` (toast `storage_indexer_already_running` if active), otherwise call `IndexingManager.startManualRefresh(...)` with `IndexingUiHelper.showIndexingProgressDialog(...)`; on completion reload indexed count & last-indexed timestamp on the current screen.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/StorageIndexerActivity.kt:1-464` + `activity_storage_indexer.xml` + `activity_storage_indexer_tv.xml`
  - Add **"Index Now" / "Refresh Index"** button (`btnRefreshIndex`) in the top card/header (Mobile: `MaterialButton` with `ic_refresh`; TV: `selector_tv_button_yellow` with `tv_button_text_selector`).
  - On click: open a UFMStandard glass dialog (`bg_dialog_glass`, `R.style.UFM_Dialog`, transparent window, embedded buttons, vertical fading scrollbars, full TV D-pad focus compliance) listing **All Storages** plus each available detected storage volume (indexed or un-indexed). Selecting one storage or **All Storages** guards against already-running jobs and runs `IndexingManager.startManualRefresh(...)` sequentially with live progress dialog, refreshing the RecyclerView counts on completion.

### Track B — Tool Shortcuts (Pin Individual Tools to Main Menu)
- `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolPreferencesManager.kt:1-53`
  - Add `TILE_ID_PREFIX = "tool_shortcut_"`, `tileIdForTool(toolId)`, `toolIdFromTileId(tileId)`, `getPinnedToolIds(context)`, `isToolPinned(context, toolId)`, `pinTool(context, toolId)`, `unpinTool(context, toolId)`, `togglePinTool(context, toolId)` backed by `KEY_PINNED_TOOLS = "pinned_tool_ids"` in `tools_hub_prefs`.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/hub/ToolsHubActivity.kt:93, 336-429` + `ToolsHubAdapter.kt` + `item_tool_card.xml` + `item_tool_card_tv.xml`
  - Refactor `launchTool()` to delegate to `ToolLauncher.launch(...)`.
  - Add `isPinned: Boolean` to `ToolsHubRow.ToolCard` (DiffUtil-aware).
  - Mobile (`item_tool_card.xml`): add top-right pin toggle `ImageView` (`btnPinTool`, `R.drawable.ic_canvas_pin`, active `colorPrimary` tint when pinned, muted tint when unpinned, `contentDescription` dynamically synced via `setAccessibleTooltip`) + card long-press fallback.
  - TV (`item_tool_card_tv.xml`): add non-focusable `imgPinBadge` (`visibility = VISIBLE` when pinned); wire `setOnLongClickListener` and `KEYCODE_MENU` to a UFMStandard TV glass dialog (`bg_dialog_glass`, `R.style.UFM_Dialog`, embedded buttons: *Open Tool*, *Pin to Main Menu* / *Unpin from Main Menu*, *Cancel*).
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageItem.kt:61, 105-133`
  - Add `val isToolShortcutTile: Boolean = false` and `val toolId: String? = null`; include `isToolShortcutTile` in `isHideable`; add `!isToolShortcutTile` to `isActualStorage`.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt:526-690, 2530-2538, 3128-3320, 4476-4510, 5142-5215, 5795`
  - Add `companion object` helper `buildPinnedToolTiles(context: Context, isTv: Boolean): List<StorageItem>` reading `ToolPreferencesManager.getPinnedToolIds(context)` → `ToolCatalog.findById(id)` (filtering out `ToolIds.UTIL_SCANNER` when `isTv == true`).
  - Append `buildPinnedToolTiles(...)` inside `buildAllKnownTiles(context)` (after `tools_tile`) and `loadStorageVolumes()` (inside `if (showFeatureTiles)`).
  - Exclude `!item.isToolShortcutTile` in `filterForTileIconPicker()`.
  - Dispatch `item.isToolShortcutTile -> item.toolId?.let { ToolLauncher.launch(this, it) }` in `onStorageTileClicked(item)`.
  - In `hideTile(item)`: if `item.isToolShortcutTile`, unpin via `ToolPreferencesManager.unpinTool(this, item.toolId!!)`, remove from `CustomTileManager` parent map if nested, show Snackbar with **Undo** (re-pins on undo), and reload volumes.
  - In `showTvEditOptionsMenu(item)`: show **"Unpin from Main Menu"** option when `item.isToolShortcutTile` is true.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/MainMenuViewModeManager.kt:16-24, 108-115, 160-197`
  - Add `const val CATEGORY_TOOLS = "category_tools"`, add it to `DEFAULT_CATEGORY_ORDER` (after `CATEGORY_UTILITIES`), insert it after `CATEGORY_UTILITIES` in `mergeCategoryOrder(...)` for users with existing saved category order, and default `isCategoryExpanded` to `true` for `CATEGORY_TOOLS` so newly pinned tools are immediately visible.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAdapter.kt:212-253, 375-420, 1949, 2206`
  - Include `item.isToolShortcutTile` in `isFeatureTile()`, route `defaultCategoryForTile()` to `MainMenuViewModeManager.CATEGORY_TOOLS`, register `CATEGORY_TOOLS` in `allCategoriesInfo` (`R.string.main_menu_category_tools` + tools icon — line 415 `if (groupItems.isNotEmpty() || ...)` automatically hides the **Tools** category when zero tools are pinned and shows it as soon as ≥1 tool is pinned), and include `isToolShortcutTile` in both `isSpecialTile` checks.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileOrderManager.kt:41-50`
  - Include `item.isToolShortcutTile` in `isFeatureTile()`.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/CustomTileActivity.kt:480-520` & `StorageTileActionHandler.kt:26-50`
  - Dispatch `item.isToolShortcutTile -> item.toolId?.let { ToolLauncher.launch(..., it) }`.

### Track C — F-Droid Placeholder & Settings Accessibility
- `app/src/foss/java/za/kilowatch/ultimatefilemanager/util/ReviewHelper.kt:14-36`
  - Guard with `if (!BuildConfig.FDROID_RATING_ENABLED)` → show `Toast.makeText(activity, R.string.rating_unavailable_fdroid_msg, Toast.LENGTH_LONG).show()` and return early (never launch the 404 F-Droid URL).
- `app/src/foss/java/za/kilowatch/ultimatefilemanager/settings/RateUsActivity.kt:79-86` & `app/src/foss/res/layout/activity_rate_us[_tv].xml`
  - Respect `BuildConfig.FDROID_RATING_ENABLED` cleanly when tapping `btnRateUs` (delegate to `ReviewHelper.launchInAppReview(this)` which displays the placeholder message without 404).
- `app/src/main/java/za/kilowatch/ultimatefilemanager/util/ReviewUiHelper.kt:51-73`
  - Add `BuildConfig.IS_FOSS` branch: set button text appropriately (`rate_us_button_play_foss` or placeholder text, never "Rate on Google Play") and respect `!BuildConfig.FDROID_RATING_ENABLED` placeholder guard matching the Amazon pattern.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/support/SupportActivity.kt:109`
  - Add `companion object { const val EXTRA_INITIAL_FORM = "extra_initial_form" }` and in `onCreate()`, if `intent.getStringExtra(EXTRA_INITIAL_FORM)` is `"bug"`, `"feature"`, or `"general"`, call `showForm(it)` directly.
- `app/src/main/res/layout/activity_settings.xml` (~L6575) & `activity_settings_tv.xml` (~L3948)
  - Add `layoutSectionAboutSupport` (`headerAboutSupport` + `cardGroupAboutSupport`) after `layoutSectionPrivacyDiagnostics` with 6 standard rows separated by dividers: `cardAbout`, `cardFuelDev`, `cardReportBug`, `cardHelpSupport`, `cardRateUs`, `cardLegal`.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`
  - Wire click listeners for all 6 rows:
    - `cardAbout` → `AboutActivity`
    - `cardFuelDev` → `SupporterLoyaltyActivity` (with `if (DeviceUtils.isAmazonDevice(this) && !BuildConfig.AMAZON_IAP_ENABLED)` toast guard)
    - `cardReportBug` → `SupportActivity` with `putExtra(SupportActivity.EXTRA_INITIAL_FORM, "bug")`
    - `cardHelpSupport` → `SupportActivity`
    - `cardRateUs` → `RateUsActivity`
    - `cardLegal` → `PolicySelectionActivity.start(this)`
  - Register all 6 rows in `applySettingsCardIcons()` (`settings_about`, `settings_fuel_dev`, `settings_report_bug`, `settings_help_support`, `settings_rate_us`, `settings_legal`).

### Track D — UI Consistency Part A (Activities & Settings → `MaterialSwitch`)
- **Convert 27 boolean option CheckBoxes → `MaterialSwitch`** across 15 `activity_*.xml` files + update Kotlin `findViewById` bindings in:
  - `AutoBackupActivity` (`activity_auto_backup[_tv].xml` + remove `app:thumbTint` outlier at `_tv:196`)
  - `EmptyFolderCleanerActivity` (`activity_empty_folder_cleaner[_tv].xml`)
  - `NetworkShareEditActivity` (`activity_network_share_edit[_tv].xml`)
  - `WebDavSetupActivity` (`activity_webdav_setup[_tv].xml`)
  - `SupportActivity` (`activity_support[_tv].xml`)
  - `GifCreatorActivity` (`activity_gif_creator[_tv].xml`)
  - `ImageCompressActivity` (`activity_image_compress[_tv].xml` — ensure `chkTargetUnitMb` fits cleanly beside `editTargetSize`)
  - `VideoToolsActivity` (`activity_video_tools.xml:222` — align `chkMuteAudio` with TV layout)
- **Upgrade 109 `SwitchMaterial` → `MaterialSwitch`** across 21 `activity_*.xml` files (`activity_settings[_tv]`, `activity_media_player_settings[_tv]`, `activity_download_settings[_tv]`, `activity_list_metadata_settings[_tv]`, `activity_file_server_tiles`, `activity_keyboard_shortcuts`, `activity_local_thumbnails[_tv]`, `activity_network_thumbnails[_tv]`, `activity_auto_backup[_tv]`, `activity_download_manager[_tv]`, `activity_file_tags_settings`, `activity_floating_bar_manage`) and update all strict `findViewById<SwitchMaterial>` casts in corresponding Kotlin classes.
- **Fix TV focusable-row wrappers** on `activity_download_settings_tv.xml` (6 switches), `activity_advanced_sync_edit_tv.xml` (6 switches), and `activity_sync_edit_tv.xml` (1 switch).

### Track E — UI Consistency Part B (Dialogs, Sheets, Items & Programmatic Kotlin → `MaterialSwitch`)
- **Convert 17 dialog option CheckBoxes → `MaterialSwitch`** across 14 `dialog_*.xml` files (`dialog_archive_options_tv`, `dialog_background_conflict`, `dialog_conflict_mobile`, `dialog_convert_pdf[_tv]`, `dialog_duplicate_strategy[_tv]`, `dialog_file_delete_confirm[_tv]`, `dialog_saf_file_action[_tv]`, `dialog_ufm_decrypt_prompt[_tv]`, `dialog_ufm_encrypt_options[_tv]`, `dialog_volume_guidance`) + update Kotlin bindings and wrap TV dialog switches in focusable `selector_tv_button` rows.
- **Convert 6 programmatic Kotlin option CheckBoxes → `MaterialSwitch`**: `ChecksumDialogFragment.kt:254`, `NetworkBrowserActivity.kt:6730`, `NetworkFileOpener.kt:211`, `FileViewerRouter.kt:556`, `SmartSortSheet.kt:553`, `SmartSortTvActivity.kt:510`.
- **Upgrade 4 `SwitchCompat` & 25 `SwitchMaterial` → `MaterialSwitch`** across non-activity layouts (`dialog_create_custom_tile[_tv]`, `dialog_subtitle_style[_tv]`, `bottom_sheet_record_screen`, `dialog_archive_options`, `dialog_batch_download[_tv]`, `dialog_direct_download[_tv]`, `dialog_download_scheduler[_tv]`, `dialog_download_speed_limit[_tv]`, `dialog_flat_view_settings[_tv]`, `item_extract_apk_toggle_*`, `item_file[_tv]`, `item_toolbar_icon*`) + update Kotlin casts and fix TV focus rows on `dialog_subtitle_style_tv.xml:367` and `dialog_bookmark_create_group_tv.xml:112`.

### Track F — Icon Tooltips Infrastructure & XML Accessibility Cleanup
- `app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt:405-445`
  - Inside `onActivityCreated`: post `IconTooltipHelper.attachTooltips(activity.window?.decorView)` unconditionally on `mainHandler` (guarded by `!activity.isFinishing && !activity.isDestroyed`).
  - Register `FragmentLifecycleCallbacks.onFragmentViewCreated` on `activity as? FragmentActivity` to run `IconTooltipHelper.attachTooltips(v)`.
- Dynamic tooltip sync sites (using `setAccessibleTooltip`):
  - `FloatingQuickActionBar.kt:445`, `TabAdapter.kt` (`btnTabClose`, `btnAddTab`), `UFMPlayerActivity.kt:5329`, `FileBrowserActivity.kt:4427`, `FileBrowserFragment.kt:3076`, `NetworkBrowserActivity.kt:3670`, `NetworkBrowserFragment.kt:2194`, `TabbedBrowserActivity.kt:2540`, `StorageBrowserActivity.kt:2404-2466, 7300-7308`.
- Non-Fragment AlertDialogs: call `IconTooltipHelper.attachTooltips(dialogView)` in `UfmDialogHelper.kt` and standalone AlertDialogs with icon buttons (`dialog_remote_tv_folder_picker`, `dialog_remote_device_row`, `dialog_torrent_download`, `dialog_server_guide`, `dialog_create_custom_tile_tv`).
- Primary & Secondary XML `contentDescription` cleanup:
  - Fix wrapper `contentDescription` placement in `activity_storage_browser.xml:339-350` (`btnDismissTipJar`) and `activity_settings.xml:955-1366` (7 `btnEditPreset*` wrappers).
  - Add missing `contentDescription` to `activity_storage_browser[_tv].xml` (`btnToggleGrid`, `btnToggleList`, `btnManageTiles`) and all 52 secondary layout files (132 missing/`@null` interactive icon buttons).
  - Extract 33 hardcoded English `contentDescription` strings to `strings.xml`.

---

## Data Model
- **`StorageItem` (extended):**
  ```kotlin
  val isToolShortcutTile: Boolean = false,
  val toolId: String? = null
  ```
  - Deterministic tile ID: `"tool_shortcut_${toolDef.id}"`.
- **`ToolPreferencesManager` (`tools_hub_prefs`, already backed up by `SettingsBackupManager`):**
  - `KEY_PINNED_TOOLS = "pinned_tool_ids"` — JSON array of `ToolIds.*` strings preserving user pin order (e.g., `["pdf_merge","img_exact_size","vid_trim"]`).
- **`SupportActivity` Intent Extra:**
  - `EXTRA_INITIAL_FORM = "extra_initial_form"` (`"bug"` | `"feature"` | `"general"`).
- **`BuildConfig` Flag:**
  - `BuildConfig.FDROID_RATING_ENABLED: Boolean` (`false` across all store flavors until published on F-Droid).

---

## Dependencies
- **Zero new third-party dependencies.**
- Uses existing AndroidX / Material 3 / Android SDK (API 26+) components:
  - `com.google.android.material.materialswitch.MaterialSwitch`
  - `androidx.core.widget.TooltipCompat` / `android.view.View.setTooltipText`
  - `androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks`
  - `androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener`

---

## Test Plan
1. **Automated Unit Tests (`./gradlew testMobileGoogleDebugUnitTest testMobileFossDebugUnitTest`):**
   - `SettingsManifestResolutionTest` — confirms all 6 new Settings activities resolve in both Google and FOSS manifests.
   - `ToolPinningLogicTest` — verifies pin/unpin/toggle order, dedup, tile ID prefixing, `StorageItem.isHideable` / `isActualStorage`, `TileOrderManager.isFeatureTile`, and `MainMenuViewModeManager.mergeCategoryOrder` inserting `CATEGORY_TOOLS`.
   - `IconTooltipHelperTest` — verifies icon-only qualification, `isLongClickable` skip, `excludeIds` skip, and non-clickable decorative `ImageView` rejection.
2. **Build Verification:**
   - `./gradlew assembleMobileGoogleDebug`
   - `./gradlew assembleMobileFossDebug`
   - Zero `SwitchMaterial` / `SwitchCompat` references remaining in `app/src/main/res/layout*` (verified via grep audit).
3. **Localization Verification:**
   - `python -u translate_strings.py verify` (as the final implementation step).
4. **Manual Device Verification (Mobile + Android TV):**
   - **Track A:** Trigger Refresh Index on `StorageIndexDetailActivity` and Index Now on `StorageIndexerActivity`; verify live progress, deleted-file pruning, and double-tap guard.
   - **Track B:** Pin/unpin multiple tools from Tools Hub (Mobile & TV); verify tiles appear and launch across Modern Categorized, Classic List, Classic Grid, Custom Canvas, Custom Tiles, and Edge Menu; verify unpin + Undo; verify backup/restore preserves pinned tools.
   - **Track C:** Verify FOSS build tapping Rate on F-Droid shows placeholder (no 404); verify all 6 new Settings rows launch correctly on Mobile & TV, appear in Settings Search, and highlight properly under TV D-pad focus.
   - **Tracks D & E:** Spot-check converted switches across Auto Backup, Empty Folder Cleaner, Network Share Edit, WebDAV, Image Compress, Video Tools, and dialogs on Mobile & TV (no `ClassCastException`, crisp TV row focus, multi-select & legal checkboxes untouched).
   - **Track F:** Long-press icon-only buttons across Main Menu, File/Network Browsers (Standalone/Tab/Twin), FloatingQuickActionBar, Settings, Media Player, Slideshow, and Dialogs; verify tooltips appear in the active language and verify `btnToggleGrid`/`btnToggleList` long-press menus, `dividerHandle` drag, and tab pill drag still work normally.

---

## Risks & Mitigations
- **Risk 1: `ClassCastException` during `CheckBox`/`SwitchMaterial`/`SwitchCompat` → `MaterialSwitch` migration (Tracks D & E).**
  - *Mitigation:* Every XML widget edit is paired in the same task with grepping all Kotlin references to that view ID and updating strict casts to `MaterialSwitch` (or `CompoundButton`), verified by full Google + FOSS debug compilation and runtime spot-checks.
- **Risk 2: Tooltips stealing clicks from parent rows or overriding existing long-press gestures (Track F).**
  - *Mitigation:* `IconTooltipHelper` strictly requires `view.isClickable && !view.isLongClickable`, runs after `onCreate` via `mainHandler.post` (after all `setOnLongClickListener` calls), explicitly excludes `R.id.dividerHandle`, and never attaches to RecyclerView item roots or non-clickable decorative `ImageView`s.
- **Risk 3: File-merge collisions across parallel subagents.**
  - *Mitigation:* 3-wave execution separates Track C (`activity_settings[_tv].xml`, `SupportActivity.kt`) from Track D, and Track B (`StorageBrowserActivity.kt`) from Track F.
- **Risk 4: Manual index refresh racing with async deletion or background reconciliation (Track A).**
  - *Mitigation:* Never call async `clearIndexForStorage()` before scanning; instead run `firstTimeFullIndex` + `reconcileDeletedEntries` sequentially in one `activeIndexingJobs[storageId]` coroutine and expose `reconcilingStorages` in `isIndexing()`.
- **Risk 5: Stale non-English FOSS translations if existing F-Droid strings are edited (Track C).**
  - *Mitigation:* Prefer adding a new `rating_unavailable_fdroid_msg` key; if any existing key in `app/src/foss/res/values/strings.xml` is modified, delete that key from `app/src/foss/res/values-pl/strings.xml` per `AGENTS.md`.
- **Risk 6: Label truncation or switch thumb/track clipping when replacing compact `CheckBox` with wider/taller `MaterialSwitch` (Tracks D & E).**
  - *Mitigation:* Enforce the Zero-Clipping Layout Rule on every converted XML and programmatic toggle (`0dp` + `layout_weight="1"` multi-line label + `wrap_content` `MaterialSwitch` with `12dp` spacing, no cramped fixed widths/heights), and visually verify narrow screens & verbose text during `/verify` and `/test`.
