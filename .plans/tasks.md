# Task List: Usability, UI Consistency & Navigation Polish Pack (6 Enhancements)

> **Execution Strategy:** Designed for parallel multi-agent execution during `/implement`. Shared files (`build.gradle.kts`, `strings.xml`) are completed first in **Setup**, followed by **Foundation**, then **Wave 1** (Tracks A, B, C, E in parallel — 100% disjoint file ownership) and **Wave 2** (Tracks D, F in parallel — 100% disjoint file ownership).

## Setup (Coordinator — Shared Files First)
- [x] [T001] [P] Add `buildConfigField("Boolean", "FDROID_RATING_ENABLED", "false")` to `google`, `amazon`, and `foss` product flavors in `app/build.gradle.kts` — unblocks Track C FOSS placeholder checks.
- [x] [T002] [P] Add all new English string resources to `app/src/main/res/values/strings.xml` (Storage Indexer refresh & storage-picker dialog, Tool Shortcuts & `main_menu_category_tools`, Settings About & Support section & search tags, and missing/extracted `contentDescription` tooltip labels) and add `rating_unavailable_fdroid_msg` to `app/src/foss/res/values/strings.xml` (if any existing FOSS English key is modified, delete that key from `app/src/foss/res/values-pl/strings.xml`) — unblocks all tracks.
- [x] [T003] [P] Run `python -u translate_strings.py verify` to sync translations (launch immediately after `strings.xml` is updated, in parallel with remaining tasks; verify completion before final commit).

## Foundation (Shared Pure-Kotlin Utilities)
- [x] [T004] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolLauncher.kt` (extracting the 40-tool dispatch from `ToolsHubActivity.launchTool()`) and extend `ToolPreferencesManager.kt` with `pinned_tool_ids` JSON-array persistence and `tool_shortcut_*` tile ID helpers — unblocks Track B.
- [x] [T005] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/IconTooltipHelper.kt` (Mobile-only via `DeviceUtils.isTvDevice(context)` guard, strict `isClickable && !isLongClickable` icon-only filter, `DEFAULT_EXCLUDED_IDS = setOf(R.id.dividerHandle)`, tagged-once `RecyclerView.OnChildAttachStateChangeListener` skipping item roots, and `View.setAccessibleTooltip(text)` extension) — unblocks Track F.

## Feature Implementation

### Wave 1 — Parallel Subagent Execution (Tracks A, B, C, E — Zero Overlapping Files)

#### Track A — Storage Indexer Manual Refresh (Subagent A)
*Owned files: `FileIndexingService.kt`, `IndexingRepository.kt`, `IndexingManager.kt`, `StorageIndexDetailActivity.kt`, `StorageIndexerActivity.kt`, `activity_storage_index_detail[_tv].xml`, `activity_storage_indexer[_tv].xml`*
- [x] [T006] [P] Add race-free `startManualRefresh(storageId, storagePath, storageType)` to `FileIndexingService.kt` (sequential `firstTimeFullIndex` + `reconcileDeletedEntries` on a single job), include `reconcilingStorages` in `IndexingRepository.isIndexing()`, and expose `IndexingManager.startManualRefresh(...)`.
- [x] [T007] Add **Refresh Index** action row (`cardRefreshIndex`) above `cardDeleteRecords` in `StorageIndexDetailActivity.kt`, `activity_storage_index_detail.xml`, and `activity_storage_index_detail_tv.xml` (with already-indexing guard, `IndexingUiHelper.showIndexingProgressDialog`, and in-place stats refresh on completion).
- [x] [T008] Add **Index Now / Refresh Index** button (`btnRefreshIndex`) and a UFMStandard glass storage-picker dialog (**All Storages** + each available detected storage volume, Mobile & TV D-pad focus compliant) in `StorageIndexerActivity.kt`, `activity_storage_indexer.xml`, and `activity_storage_indexer_tv.xml`, running sequential refresh with live progress and updating adapter counts on completion.

#### Track B — Tool Shortcuts on Main Menu (Subagent B)
*Owned files: `ToolsHubActivity.kt`, `ToolsHubAdapter.kt`, `item_tool_card[_tv].xml`, `StorageItem.kt`, `MainMenuViewModeManager.kt`, `StorageAdapter.kt`, `TileOrderManager.kt`, `StorageBrowserActivity.kt`, `CustomTileActivity.kt`, `StorageTileActionHandler.kt`*
- [x] [T009] Refactor `ToolsHubActivity.kt` to delegate to `ToolLauncher.launch(...)`, add `isPinned` to `ToolsHubRow.ToolCard` in `ToolsHubAdapter.kt`, add pin toggle button + long-press on Mobile (`item_tool_card.xml`), and add non-focusable pin badge + long-press OK / Menu UFMStandard TV glass dialog on TV (`item_tool_card_tv.xml`).
- [x] [T010] Add `isToolShortcutTile` and `toolId` to `StorageItem.kt` (update `isHideable` and `isActualStorage`), add built-in `CATEGORY_TOOLS` (expanded by default, inserted after `CATEGORY_UTILITIES` in `DEFAULT_CATEGORY_ORDER` and `mergeCategoryOrder`) to `MainMenuViewModeManager.kt`, and update `StorageAdapter.kt` (`isFeatureTile`, `defaultCategoryForTile -> CATEGORY_TOOLS`, `allCategoriesInfo` so empty Tools category stays hidden, `isSpecialTile`) and `TileOrderManager.kt` (`isFeatureTile`).
- [x] [T011] Wire `buildPinnedToolTiles(context, isTv)` (excluding `util_scanner` on TV) into `StorageBrowserActivity.kt` (`buildAllKnownTiles`, `loadStorageVolumes`, `onStorageTileClicked`, `hideTile` unpin with Snackbar Undo + CustomTileManager cleanup, `showTvEditOptionsMenu`, `filterForTileIconPicker`), plus `CustomTileActivity.kt` (`navigateTile`) and `StorageTileActionHandler.kt` (`launchTile`).

#### Track C — F-Droid Placeholder & Settings Accessibility (Subagent C)
*Owned files: `app/src/foss/.../ReviewHelper.kt`, `app/src/foss/.../RateUsActivity.kt`, `app/src/foss/res/layout/activity_rate_us[_tv].xml`, `ReviewUiHelper.kt`, `SupportActivity.kt`, `SettingsActivity.kt`, `activity_settings[_tv].xml`*
- [x] [T012] [P] Guard `app/src/foss/java/za/kilowatch/ultimatefilemanager/util/ReviewHelper.kt` and `RateUsActivity.kt` with `BuildConfig.FDROID_RATING_ENABLED` (showing `R.string.rating_unavailable_fdroid_msg` toast instead of opening a 404 URL), and add `BuildConfig.IS_FOSS` branch to `ReviewUiHelper.kt` (avoiding Google Play copy and respecting `FDROID_RATING_ENABLED`).
- [x] [T013] Add `EXTRA_INITIAL_FORM` support to `SupportActivity.kt` and add the **About & Support** section (`layoutSectionAboutSupport`: `cardAbout`, `cardFuelDev` with Amazon `AMAZON_IAP_ENABLED` guard, `cardReportBug` with `EXTRA_INITIAL_FORM = "bug"`, `cardHelpSupport`, `cardRateUs`, `cardLegal`) to `SettingsActivity.kt` (including `applySettingsCardIcons()`), `activity_settings.xml`, and `activity_settings_tv.xml`.

#### Track E — UI Consistency Part B: Dialogs, Sheets, Items & Programmatic Kotlin → `MaterialSwitch` (Subagent E)
*Owned files: 14 `dialog_*.xml` checkbox files + Kotlin bindings, 6 programmatic Kotlin files, 4 `SwitchCompat` & 25 `SwitchMaterial` non-activity XMLs + Kotlin bindings*
- [x] [T014] [P] Convert all 17 boolean option CheckBoxes across 14 `dialog_*.xml` files (`dialog_archive_options_tv`, `dialog_background_conflict`, `dialog_conflict_mobile`, `dialog_convert_pdf[_tv]`, `dialog_duplicate_strategy[_tv]`, `dialog_file_delete_confirm[_tv]`, `dialog_saf_file_action[_tv]`, `dialog_ufm_decrypt_prompt[_tv]`, `dialog_ufm_encrypt_options[_tv]`, `dialog_volume_guidance`) to `MaterialSwitch` following the Zero-Clipping Layout Rule and TV focusable-row pattern, updating all Kotlin `findViewById` bindings.
- [x] [T015] Convert all 6 programmatic Kotlin option CheckBoxes (`ChecksumDialogFragment.kt:254`, `NetworkBrowserActivity.kt:6730`, `NetworkFileOpener.kt:211`, `FileViewerRouter.kt:556`, `SmartSortSheet.kt:553`, `SmartSortTvActivity.kt:510`) to `MaterialSwitch` with unclipped full-width layouts (preserving `PolicyViewBuilder.kt:472` legal consent CheckBox).
- [x] [T016] Upgrade all 4 `SwitchCompat` (`dialog_create_custom_tile[_tv]`, `dialog_subtitle_style[_tv]`) and 25 `SwitchMaterial` in non-activity XMLs (`bottom_sheet_record_screen`, `dialog_archive_options`, `dialog_batch_download[_tv]`, `dialog_direct_download[_tv]`, `dialog_download_scheduler[_tv]`, `dialog_download_speed_limit[_tv]`, `dialog_flat_view_settings[_tv]`, `item_extract_apk_toggle_*`, `item_file[_tv]`, `item_toolbar_icon*`) to `MaterialSwitch`, update strict Kotlin casts, and fix TV focusable rows on `dialog_subtitle_style_tv.xml:367` and `dialog_bookmark_create_group_tv.xml:112` (preserving all 45 multi-select & 2 dialog legal CheckBoxes).

---

### Wave 2 — Parallel Subagent Execution (Tracks D & F — Runs After Wave 1 Handoffs, Zero Overlapping Files)

#### Track D — UI Consistency Part A: Activity & Settings Layouts → `MaterialSwitch` (Subagent D)
*Owned files: 15 option-checkbox `activity_*.xml` + Kotlin bindings, 21 `SwitchMaterial` `activity_*.xml` (including `activity_settings[_tv].xml` & `SettingsActivity.kt`) + Kotlin bindings, 2 TV direct-focus `activity_*_sync_edit_tv.xml`*
- [x] [T017] [P] Convert all 27 boolean option CheckBoxes across 15 `activity_*.xml` files (`AutoBackupActivity`, `EmptyFolderCleanerActivity`, `NetworkShareEditActivity`, `WebDavSetupActivity`, `SupportActivity`, `GifCreatorActivity`, `ImageCompressActivity`, `VideoToolsActivity`) to `MaterialSwitch` enforcing the Zero-Clipping Layout Rule and TV focusable-row pattern, remove the `app:thumbTint` outlier in `activity_auto_backup_tv.xml:196`, and update all corresponding Kotlin `findViewById` bindings.
- [x] [T018] [P] Upgrade all 109 `SwitchMaterial` across 21 `activity_*.xml` files (including `activity_settings[_tv].xml` and `SettingsActivity.kt`) to `MaterialSwitch`, update all strict Kotlin casts, wrap direct-focus TV switches in `activity_download_settings_tv.xml`, `activity_advanced_sync_edit_tv.xml`, and `activity_sync_edit_tv.xml` in focusable TV rows, fix the 7 `btnEditPreset*` wrapper `contentDescription` attributes in `activity_settings.xml:955-1366` (keeping `activity_settings.xml` disjoint from Track F), and preserve all 44 multi-select CheckBoxes in EXIF Tools & Smart Sort.

#### Track F — Icon Tooltips Infrastructure & XML Accessibility Cleanup (Subagent F)
*Owned files: `UfmApplication.kt`, `FloatingQuickActionBar.kt`, `TabAdapter.kt`, `UFMPlayerActivity.kt`, `UfmDialogHelper.kt`, standalone AlertDialog icon-button call sites, dynamic label sites in `FileBrowser*`/`NetworkBrowser*`/`TabbedBrowserActivity`/`StorageBrowserActivity`, `activity_storage_browser[_tv].xml`, and 52 secondary XML files (excluding `activity_settings.xml`)*
- [x] [T019] [P] Wire `IconTooltipHelper.attachTooltips` globally in `UfmApplication.kt` (`onActivityCreated` + `FragmentLifecycleCallbacks.onFragmentViewCreated` on Mobile only), wire `IconTooltipHelper.attachTooltips(dialogView)` into `UfmDialogHelper.kt` and standalone AlertDialogs with icon buttons, and wire `setAccessibleTooltip` at all dynamic label sites (`FloatingQuickActionBar.kt:445`, `TabAdapter.kt`, `UFMPlayerActivity.kt:5329`, `FileBrowserActivity.kt:4427`, `FileBrowserFragment.kt:3076`, `NetworkBrowserActivity.kt:3670`, `NetworkBrowserFragment.kt:2194`, `TabbedBrowserActivity.kt:2540`, `StorageBrowserActivity.kt:2404-2466,7300-7308`).
- [x] [T020] Fix `contentDescription` issues in `activity_storage_browser[_tv].xml` (`btnDismissTipJar` wrapper, `btnToggleGrid`, `btnToggleList`, `btnManageTiles`) and fix all 132 missing/`@null` and 33 hardcoded English `contentDescription` icon buttons across the 52 secondary layout files (Smart Sort reset buttons, Slideshow, Twin Player, Text/Spreadsheet viewers, UFMPlayer, ZipViewer, MediaGallery, IconCustomization, FABs, Dialogs, and List items).

#### Flavour Resource Sweep
- [x] [T021] Sweep `app/src/foss/res/` and all other flavour source sets for any resource overrides impacted by Tracks C–F, and run a codebase-wide check confirming zero remaining `SwitchMaterial` or `SwitchCompat` references in `app/src/*/res/layout*`.

## Code Review
- [x] [T022] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval).

## Polish & Testing
- [x] [T023] Create `ToolPinningLogicTest.kt` and `IconTooltipHelperTest.kt`, verify each test fails on a broken condition before trusting green passes, and run `./gradlew testMobileGoogleDebugUnitTest` (including `SettingsManifestResolutionTest`).
- [x] [T024] [P] Run `./gradlew assembleMobileGoogleDebug` and verify a clean debug build with zero errors.
- [x] [T025] Confirm `python -u translate_strings.py verify` (started in `[T003]`) has completed cleanly and update `CHANGELOG.md` with a single batched entry under the current top version header (no version bump).
- [x] [T026] Stage all feature changes (excluding unrelated dirty submodules) and make a git commit.
- [x] [T027] Run `/reddit` (producing `.plans/reddit-post.md`) — pre-approved; do not pause for approval.
