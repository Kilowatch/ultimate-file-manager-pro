# Specification: Usability, UI Consistency & Navigation Polish Pack (6 Enhancements)

## Overview
Deliver six targeted usability, navigation, and UI-consistency improvements requested in `feature.txt`: (1) a manual **"Index Now" / "Refresh Index"** action in Settings → Storage Indexer; (2) pinning any individual tool from the Tools Hub to UFM's Main Menu as a tile; (3) replacing the broken 404 **"Rate on F-Droid"** link in FOSS builds with a clean coming-soon placeholder; (4) making **About**, **Fuel the Developer**, **Report Bugs**, **Help & Support**, **Rate Us**, and **Legal & Policies** directly accessible from Settings; (5) standardizing all boolean option toggles across the app onto Material 3 **`MaterialSwitch`** while preserving legitimate multi-select and legal consent checkboxes; and (6) adding **long-press tooltips** across all interactive icon-only buttons app-wide without breaking existing long-press gestures.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV (full Android TV 3-state D-pad focus, selected/checked state, and unfocused readability compliance, respecting the active Colorblind Palette)
- **Store Flavours:** All flavours — Google Play, Amazon Appstore, and FOSS / F-Droid (zero new third-party dependencies; flavor-specific guards for F-Droid rating placeholder and Amazon IAP availability)
- **Browser & Home Surface Modes:**
  - All 5 Main Menu layouts on Mobile & Android TV: **Modern Categorized**, **Custom Canvas**, **Classic List**, **Classic Grid**, and **Android TV Main Menu** (plus **Custom Tiles** and **Edge Menu**)
  - All browser container modes for Icon Tooltips & dialog consistency: **Standalone**, **Tabbed**, and **Twin Window** (plus all 162 Activities, 40 DialogFragments/BottomSheets, and media viewers/editors/tools)

## User Stories
- **US-01 (Storage Indexer Refresh):** As a UFM user, I want an **"Index Now" / "Refresh Index"** button in Settings → Storage Indexer (both on the indexer hub and on an indexed storage's detail screen) so I can manually refresh my file index immediately without waiting for background reconciliation.
- **US-02 (Tool Shortcuts on Main Menu):** As a power user who frequently uses specific tools (e.g., *Merge PDFs*, *Compress to Exact Size*, *Trim Video*, *Video to MP3*), I want to pin any individual tool from the Tools Hub to my UFM Main Menu as a tile so I can launch it in one tap and organize it like any other tile (reorder, color, move into a Custom Tile, or place on Custom Canvas).
- **US-03 (F-Droid Placeholder):** As a FOSS build user, when I tap **"Rate on F-Droid"** (in Rate Us, About, or the in-app review prompt), I want to see a clear placeholder notice instead of being sent to a broken 404 webpage.
- **US-04 (Settings Accessibility):** As a user navigating UFM, I want **About**, **Fuel the Developer**, **Report Bugs**, **Help & Support**, **Rate Us**, and **Legal & Policies** accessible directly from the Settings screen (both Mobile and Android TV, and searchable via Settings search) so everything is in one intuitive place.
- **US-05 (UI Toggle Consistency):** As a user configuring options across Settings, tools, and dialogs, I want all on/off option toggles to use a single cohesive switch style (**Material 3 `MaterialSwitch`**) rather than mixing checkboxes, Material 2 switches, and AppCompat switches, while multi-select checklists and legal consent boxes remain checkboxes.
- **US-06 (Icon-Only Button Tooltips):** As a user exploring toolbars, floating quick bars, viewers, editors, and dialogs, I want long-pressing any icon-only button to show a localized tooltip describing its action, without overriding buttons that already have dedicated long-press menus or drag gestures.

## Functional Requirements

### 1. Settings → Storage Indexer: Manual "Index Now" / "Refresh Index"
- **FR-01 (Storage Detail "Refresh Index" Action):** Add a **"Refresh Index"** action row (`cardRefreshIndex`) in `StorageIndexDetailActivity` (Mobile and Android TV) inside the Maintenance section above **Delete Indexed Records**. Tapping it triggers an immediate refresh of that storage volume's index.
- **FR-02 (Storage Indexer Hub "Index Now" / "Refresh Index" Dialog):** Add a top-level **"Index Now" / "Refresh Index"** button in `StorageIndexerActivity` (Mobile and Android TV). Tapping it opens a UFMStandard glass dialog (`bg_dialog_glass`, `R.style.UFM_Dialog`, embedded buttons, full TV D-pad focus compliance) listing **All Storages** as well as each individual available detected storage volume (whether already indexed or not yet indexed), allowing the user to select either all storages or a specific storage to index/refresh immediately, and updating displayed indexed file counts on completion.
- **FR-03 (Race-Free Refresh & Live Progress):**
  - Manual refresh MUST execute off the main thread, prune deleted entries (`reconcileDeletedEntries`) alongside scanning new/updated files, and MUST NOT race with async deletion (`clearIndexForStorage`).
  - Manual refresh MUST show live progress via UFM's standard `IndexingUiHelper.showIndexingProgressDialog(...)` (with **Run in Background** and **Cancel**), and remain on the Storage Indexer / Detail screen upon completion (updating counts and last-indexed timestamp) rather than navigating away to `FileBrowserActivity`.
  - If indexing or reconciliation is already active for a target storage, tapping Refresh MUST NOT start a duplicate concurrent scan; it must safely inform the user or re-attach to the active progress.

### 2. Tool Shortcuts: Pin Individual Tools to Main Menu as Tiles
- **FR-04 (Shared Tool Launcher):** Extract the 40-tool launch dispatch from `ToolsHubActivity.launchTool()` into a reusable `ToolLauncher` utility (`buildIntent` + `launch`) so Tools Hub, Main Menu, Custom Tiles, and Edge Menu all launch any tool identically and record recent tool usage.
- **FR-05 (Pin / Unpin UX in Tools Hub):**
  - **Mobile:** Each tool card in `ToolsHubActivity` (`item_tool_card.xml`) MUST provide a clear pin toggle button (visual active state when pinned) plus long-press support to pin/unpin the tool to/from the Main Menu, with immediate visual feedback (Toast/Snackbar).
  - **Android TV:** Each tool card (`item_tool_card_tv.xml`) MUST keep a single clean D-pad focusable target, display a non-focusable pinned badge when pinned, and allow pinning/unpinning via long-press OK or Menu key (opening a TV glass dialog with *Open Tool* and *Pin to Main Menu* / *Unpin from Main Menu*).
- **FR-06 (Main Menu Tile Registration Across All 5 Layouts):**
  - Pinned tools MUST appear as first-class Main Menu tiles (`id = "tool_shortcut_<toolId>"`, `isToolShortcutTile = true`, `toolId = def.id`) across **Modern Categorized**, **Classic List**, **Classic Grid**, **Custom Canvas** (selectable in `CanvasAddCardSheet`), **Android TV Main Menu**, **Custom Tiles** (`buildAllKnownTiles`), and **Edge Menu**.
  - In **Modern Categorized** mode, pinned tools MUST appear under a dedicated built-in **"Tools"** category (`MainMenuViewModeManager.CATEGORY_TOOLS`, expanded by default), which MUST remain **hidden** whenever zero tools are pinned and automatically appear as soon as at least one tool is pinned (and disappear again if all tools are unpinned).
  - Pinned tool tiles MUST NEVER appear in folder/file/storage/certificate picker modes (`showFeatureTiles == false`) or in `StorageRenameActivity` or `filterForTileIconPicker()`.
  - `util_scanner` (`DocumentScannerActivity`) MUST be excluded on Android TV (matching existing Tools Hub & Main Menu TV rules).
- **FR-07 (Unpinning from Main Menu & Backup Persistence):**
  - Tapping the Edit Mode remove/hide button (`✕`) on a pinned tool tile in `StorageBrowserActivity` (or selecting **Unpin from Main Menu** in TV edit options) MUST unpin the tool cleanly (with Snackbar + **Undo**) and clean up any Custom Tile parent reference.
  - Pinned tool IDs MUST be persisted in `tools_hub_prefs` (`ToolPreferencesManager`) so they are automatically included in Settings Backup & Restore (`SettingsBackupManager.kt` already backs up `tools_hub_prefs`).

### 3. Broken "Rate on F-Droid" Link (404 → Placeholder)
- **FR-08 (FOSS Rating Placeholder Flag & Safe Handler):**
  - Add a `BuildConfig.FDROID_RATING_ENABLED` flag (default `false` until UFM is published on F-Droid), mirroring the existing `BuildConfig.AMAZON_RATING_ENABLED` pattern.
  - When `BuildConfig.FDROID_RATING_ENABLED` is `false`, `app/src/foss/.../ReviewHelper.launchInAppReview()` MUST NOT open `https://f-droid.org/packages/<packageName>` (which returns 404); instead, it MUST show a friendly localized placeholder message explaining that the F-Droid listing is coming soon (and optionally noting GitHub for feedback).
- **FR-09 (Consistent FOSS Copy Across Rate Us, About & In-App Review Prompt):**
  - Update `app/src/foss/.../RateUsActivity.kt` and `app/src/main/.../ReviewUiHelper.kt` so FOSS builds display FOSS-appropriate copy (never "Rate on Google Play") and respect `FDROID_RATING_ENABLED` without launching a 404 URL.
  - If any existing English string key in `app/src/foss/res/values/strings.xml` is modified, delete that key from all non-English FOSS translation files (`app/src/foss/res/values-*/strings.xml`, specifically `values-pl/strings.xml`).

### 4. Settings Accessibility (About, Fuel the Developer, Report Bugs & More)
- **FR-10 (New "About & Support" Section in Settings):**
  - Add an **About & Support** section (`layoutSectionAboutSupport`) at the bottom of `SettingsActivity` (both `activity_settings.xml` and `activity_settings_tv.xml`, immediately after Privacy & Diagnostics) containing clickable rows for:
    1. **About** (`cardAbout` → `AboutActivity`)
    2. **Fuel the Developer** (`cardFuelDev` → `SupporterLoyaltyActivity`; respects Amazon `AMAZON_IAP_ENABLED` guard matching `StorageBrowserActivity`)
    3. **Report Bugs** (`cardReportBug` → `SupportActivity` opened directly to the Bug Report form via `EXTRA_INITIAL_FORM = "bug"`)
    4. **Help & Support** (`cardHelpSupport` → `SupportActivity`)
    5. **Rate Us** (`cardRateUs` → `RateUsActivity`)
    6. **Legal & Policies** (`cardLegal` → `PolicySelectionActivity.start(this)`)
- **FR-11 (Direct Bug Report Launch, Search, Icons & TV Focus):**
  - `SupportActivity` MUST support an optional `EXTRA_INITIAL_FORM` intent extra (`"bug"`, `"feature"`, `"general"`) so tapping **Report Bugs** in Settings opens directly on the bug report form.
  - All new rows MUST work automatically with Settings Search (`filterSettings` + localized search tags), Custom Settings Card Icons (`applySettingsCardIcons`), Android TV yellow focus (`attachTvSettingsRowFocus`), and pass `SettingsManifestResolutionTest`.

### 5. UI Consistency: Standardize Option Toggles to `MaterialSwitch`
- **FR-12 (Convert Boolean Option CheckBoxes to `MaterialSwitch`):**
  - Standardize all **50** boolean option/setting checkboxes across the app to **`com.google.android.material.materialswitch.MaterialSwitch`**:
    - **27** option checkboxes across **15** `activity_*.xml` files (8 activity pairs: Auto Backup, Empty Folder Cleaner, Network Share Edit, WebDAV Setup, Support, GIF Creator, Image Compress, Video Tools) + update their Kotlin `findViewById` bindings.
    - **17** option checkboxes across **14** `dialog_*.xml` files (Archive Options TV, Background Conflict, Conflict Mobile, Convert PDF Mobile/TV, Duplicate Strategy Mobile/TV, File Delete Confirm Mobile/TV, SAF File Action Mobile/TV, UFM Decrypt Prompt Mobile/TV, UFM Encrypt Options Mobile/TV, Volume Guidance) + update their Kotlin bindings.
    - **6** programmatic Kotlin option checkboxes (`ChecksumDialogFragment`, `NetworkBrowserActivity`, `NetworkFileOpener`, `FileViewerRouter`, `SmartSortSheet`, `SmartSortTvActivity`).
  - Resolve the Mobile/TV divergence on `activity_video_tools[_tv].xml` (`chkMuteAudio`) and ensure compact inline toggles (e.g., `chkTargetUnitMb` in `ImageCompressActivity`) remain clean and unclipped.
  - **No Truncation or Clipping Guarantee:** Because `MaterialSwitch` is wider and taller than a legacy `CheckBox`, EVERY converted option row (XML and programmatic Kotlin, Mobile and Android TV) MUST give the label `TextView` flexible width (`0dp` + `layout_weight="1"` with `layout_marginEnd="12dp"`, multi-line wrapping allowed — never clipped `singleLine="true"`), give the `MaterialSwitch` unclipped `wrap_content` dimensions (never squeezed by a tight fixed width/height or clipped by a parent container), and verify clean layout across narrow mobile screens, large font sizes, and verbose translations.
- **FR-13 (Unify Legacy Switch Classes to `MaterialSwitch`):**
  - Migrate all **134** Material 2 `SwitchMaterial` occurrences (109 in `activity_*.xml` + 25 in dialogs/sheets/items) and all **4** legacy `SwitchCompat` occurrences (`dialog_create_custom_tile[_tv].xml`, `dialog_subtitle_style[_tv].xml`) to **`MaterialSwitch`**, updating all strict Kotlin `findViewById<SwitchMaterial>` / `findViewById<SwitchCompat>` casts to `MaterialSwitch` (or `CompoundButton`) so zero `ClassCastException`s occur.
  - Remove the lone hardcoded `app:thumbTint="?attr/ufmFocusFill"` outlier in `activity_auto_backup_tv.xml:196` so all switches inherit the unified Material 3 theme styling.
- **FR-14 (Preserve Legitimate CheckBoxes):**
  - MUST NOT convert the **89** multi-select / list / filter checkboxes (`activity_exif_tools[_tv]`, `activity_smart_sort_*`, `dialog_search_filter_type[_tv]`, `bottom_sheet_tag_diff`, and all `item_*.xml` selection rows) or the **3** legal consent checkboxes (`dialog_download_legal_gate[_tv]`, `PolicyViewBuilder.kt`).
- **FR-15 (Android TV Switch Row Focus Compliance):**
  - Every `MaterialSwitch` inside an Android TV settings screen or dialog MUST follow the UFMStandard parent-row focus pattern (focusable parent row with `selector_tv_button` / `attachTvSettingsRowFocus`; switch itself `android:focusable="false" android:clickable="false"` toggled by the row click listener), fixing existing direct-focus / unhighlighted TV outliers in `dialog_subtitle_style_tv.xml`, `dialog_bookmark_create_group_tv.xml`, `activity_download_settings_tv.xml`, `activity_advanced_sync_edit_tv.xml`, and `activity_sync_edit_tv.xml`.

### 6. Icon Tooltips on Long-Press
- **FR-16 (Centralized, Non-Destructive `IconTooltipHelper` — Mobile Only):**
  - Create a centralized `IconTooltipHelper` utility gated to **Mobile devices only** (`if (DeviceUtils.isTvDevice(context)) return`, so holding OK slightly too long on an Android TV remote never suppresses a click), providing:
    - `attachTooltips(root: View, excludeIds: Set<Int> = emptySet())`: attaches `TooltipCompat.setTooltipText(view, label)` strictly to **clickable, icon-only controls** (`ImageButton`, `FloatingActionButton`, icon-only `MaterialButton`/`Button` with blank text, clickable `ImageView`, and clickable single-`ImageView` `FrameLayout` wrappers) that have a non-blank `contentDescription`, no existing `tooltipText`, and **`!view.isLongClickable`**.
    - Safe RecyclerView child attachment (via `OnChildAttachStateChangeListener` tagged once per `RecyclerView`) so inline icon-only action buttons inside list items (e.g., `btnTabClose`, `btnDelete`, `btnEditDrive`, download pause/cancel buttons) receive tooltips automatically while list row containers are never touched.
    - `View.setAccessibleTooltip(text: CharSequence?)` extension to keep `contentDescription` and `tooltipText` synchronized on dynamic buttons (`btnSelectAll`, `btnCanvasEdit`, `btnAddCustomTile`, `btnSettingsGear`, `FloatingQuickActionBar` buttons, `UFMPlayerActivity.getOrCreateExtraActionButton`).
- **FR-17 (Global Auto-Wiring Across Activities, Fragments & Dialogs):**
  - Hook `IconTooltipHelper.attachTooltips` globally in `UfmApplication`'s existing `ActivityLifecycleCallbacks.onActivityCreated` (covering all 162 Activities) and via `FragmentLifecycleCallbacks.onFragmentViewCreated` on `FragmentActivity` (covering all 40 `DialogFragment`s, `BottomSheetDialogFragment`s, and `FileBrowserFragment` / `NetworkBrowserFragment` / `TwinWindowPlayerFragment`).
  - Wire `IconTooltipHelper.attachTooltips(dialogView)` into non-Fragment `AlertDialog` helpers (`UfmDialogHelper` and standalone AlertDialogs containing icon-only buttons).
- **FR-18 (Zero Long-Press / Touch Gesture Regressions):**
  - MUST NOT attach tooltips to or interfere with:
    - `btnToggleGrid` & `btnToggleList` in `StorageBrowserActivity` (existing long-press opens view mode options)
    - `dividerHandle` in `TwinWindowActivity` (drag-to-resize touch listener)
    - Tab pill root `container` in `TabAdapter` (long-press drag/reorder/rename)
    - Non-clickable decorative `ImageView`s (must never steal clicks from parent rows)
    - RecyclerView item roots or full-screen media surfaces (`UFMPlayerActivity`, `ImageViewerActivity`, `SlideShowActivity`, `CustomCanvasView`, `TerminalActivity`)
- **FR-19 (Missing & Hardcoded `contentDescription` Accessibility Cleanup):**
  - Add localized `@string/*` `android:contentDescription` to all interactive icon-only buttons currently missing one or set to `@null` (primary screens: `activity_storage_browser[_tv].xml`, `activity_settings.xml` 7 `btnEditPreset*` wrappers; secondary screens: 52 layout files / 132 buttons including Smart Sort reset buttons, Slideshow, Twin Player, Text/Spreadsheet viewers, UFMPlayer, ZipViewer, MediaGallery, IconCustomization, FABs, Dialogs, and List items).
  - Extract the **33** hardcoded English `contentDescription` strings (TV Remote, UFM Player TV, APK Certificate, File Properties, Torrent Download, Download Transfer items) into `strings.xml` so tooltips are localized.

### 7. Android TV UI, Focus & Accessibility Compliance
- **FR-20 (Android TV 3-State Focus, Selection & Unfocused Readability):**
  - Every new or modified Android TV UI surface (Storage Indexer Refresh buttons, Tools Hub TV pin dialog/badge, Settings About & Support rows, standardized TV `MaterialSwitch` rows/dialogs) MUST strictly comply with `UFMStandard`:
    - **Focused State:** Standard yellow focus highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker) with high-contrast dark text and icons.
    - **Selected / Checked State (Unfocused):** Clear accent-tinted surface + 2dp bright accent border with crisp white text when selected/checked and unfocused.
    - **Unfocused State:** Visible frosted glass surface/outline with crisp bright white primary text and readable secondary text — never unreadable dark/grey text on dark glass.

## Non-Functional Requirements
- **NFR-01 (Main-Thread Safety):** All indexing refresh operations, deletion reconciliation, and tool-pin preference writes MUST run without blocking the main thread or causing ANRs.
- **NFR-02 (Zero New Dependencies & FOSS Compliance):** All 6 features MUST use existing Android / AndroidX / Material 3 APIs (`minSdk = 26`, `TooltipCompat` / `View.setTooltipText`, `MaterialSwitch`) with zero new dependencies and full FOSS / F-Droid compatibility.
- **NFR-03 (Localization & String Rules):** All new user-facing strings MUST be added to `strings.xml`; any modified existing English string key MUST be deleted from all non-English `values-*/strings.xml` files; `python -u translate_strings.py verify` MUST be run as the final implementation step.
- **NFR-04 (Runtime Cast Safety):** Every XML widget migration (`CheckBox` / `SwitchMaterial` / `SwitchCompat` → `MaterialSwitch`) MUST have its corresponding Kotlin `findViewById` / property type updated and verified via compilation + tests to prevent `ClassCastException`.
- **NFR-05 (Backup Backward Compatibility):** Tool shortcut persistence MUST reuse `tools_hub_prefs` without bumping backup schema version; old backups lacking `pinned_tool_ids` restore cleanly with an empty list.
- **NFR-06 (Performance of Global Tooltip Traversal):** `IconTooltipHelper.attachTooltips` MUST run in <2ms per screen (single pass, no allocations per non-matching view, idempotent via view tag on RecyclerViews).

## Edge Cases & Error States
- **Indexing Already Running:** Tapping "Index Now" / "Refresh Index" while a full scan or startup reconciliation is already active on that volume must coalesce gracefully (show current progress or toast) instead of launching overlapping jobs.
- **No Indexed Volumes Yet:** Tapping "Index Now" on `StorageIndexerActivity` when 0 volumes are indexed should prompt the user to index Internal Storage (or show clear guidance) rather than failing silently.
- **SAF Volume Unmounted / Permission Revoked During Refresh:** Catch cleanly, show user-friendly error, and preserve existing valid records.
- **Unpinning a Tool Already Placed on Custom Canvas or Inside a Custom Tile:** Unpinning must clean up `CustomTileManager` parent links and avoid crashes on Custom Canvas (either removing or cleanly handling missing shortcut card targets).
- **Android TV Tool Restrictions:** `util_scanner` is never shown or pinned on Android TV; if restored from a mobile backup onto a TV device, `buildPinnedToolTiles(..., isTv = true)` filters it out safely.
- **FOSS In-App Review Prompt Triggered Automatically:** `ReviewUiHelper` must not display "Rate on Google Play" or open a 404 F-Droid link on FOSS builds.
- **Amazon Build Tapping "Fuel the Developer" in Settings:** When `DeviceUtils.isAmazonDevice(this) && !BuildConfig.AMAZON_IAP_ENABLED`, show `R.string.billing_unavailable_amazon_coming_soon` toast (matching Main Menu behavior).
- **Inline Compact Toggle (`chkTargetUnitMb` in `ImageCompressActivity`):** Must fit cleanly beside `editTargetSize` on narrow mobile screens and TV without text clipping or layout overflow.
- **Tooltip on Non-Clickable Decorative Icons:** Decorative `ImageView`s in Settings/cards must NEVER have `tooltipText` set, or they would intercept taps from their parent row.
- **Dynamic Button Label Changes:** Toggling `btnSelectAll` (Select All ↔ Deselect All) or `btnCanvasEdit` (Edit Canvas ↔ Wallpaper) must update the tooltip text alongside `contentDescription`.
- **Android TV Remote Long-Press Safety:** `IconTooltipHelper` is gated off on Android TV (`DeviceUtils.isTvDevice(context)`) so holding OK/Select slightly too long on a TV remote never suppresses a click or interferes with Activity-level `dispatchKeyEvent` handlers, while `contentDescription` XML fixes still improve TV TalkBack accessibility.

## Out of Scope
- Publishing UFM on F-Droid (this spec adds the placeholder guarded by `FDROID_RATING_ENABLED = false`).
- Adding OS-level Android launcher shortcuts for individual tools (Feature 2 targets UFM's Main Menu tiles; OS launcher pinning can be added later if desired).
- Converting multi-select list/filter checkboxes (89 occurrences) or legal consent checkboxes (3 occurrences) into switches.
- Rewriting `RadioButton` groups or custom non-compound toggle chips (already covered by `UFMStandard`).

## Success Criteria
- [ ] **FR-01–03:** Users can manually trigger "Refresh Index" in `StorageIndexDetailActivity` and "Index Now" in `StorageIndexerActivity` (Mobile & TV), with live progress, deleted-entry pruning, updated file counts, and zero duplicate-job races.
- [ ] **FR-04–07:** Any of the 40 Tools Hub tools (39 on TV, excluding `util_scanner`) can be pinned/unpinned from Tools Hub, renders and launches across all 5 Main Menu layouts + Custom Tiles + Edge Menu, unpins cleanly with Undo, and survives Settings Backup & Restore.
- [ ] **FR-08–09:** Tapping "Rate on F-Droid" in FOSS builds (Rate Us, About, or Review Popup) never opens a 404 URL and displays the localized coming-soon placeholder.
- [ ] **FR-10–11:** Settings (Mobile & TV) displays the **About & Support** section with About, Fuel the Developer, Report Bugs (opening directly to the bug form), Help & Support, Rate Us, and Legal & Policies; all are searchable, support custom icons, pass TV focus checks, and pass `SettingsManifestResolutionTest`.
- [ ] **FR-12–15:** Zero boolean option checkboxes, zero `SwitchMaterial`, and zero `SwitchCompat` remain anywhere in the codebase — 100% of boolean option toggles use `MaterialSwitch` with verified Kotlin bindings, proper TV focus rows, zero clipped/truncated labels or squished switch tracks/thumbs (on Mobile, TV, and narrow widths), and all 92 legitimate multi-select/legal checkboxes preserved.
- [ ] **FR-16–19:** Long-pressing any interactive icon-only button across all 162 Activities, 40 DialogFragments/BottomSheets, FloatingQuickActionBar, and RecyclerView action icons displays a localized tooltip, with zero regressions on `btnToggleGrid`, `btnToggleList`, `dividerHandle`, tab drag, or row clicks.
- [ ] **FR-20 & NFR-01–06:** Both Mobile and Android TV debug builds (`assembleMobileGoogleDebug`, `assembleMobileFossDebug`) compile cleanly, all unit tests pass, Android TV 3-state focus & readability standards are verified, and `python -u translate_strings.py verify` succeeds.

---

## Technical Audit Findings & Exact Fix Blueprint (Per Track)
> Grouped into non-overlapping file-ownership tracks so `/plan`, `/tasks`, and `/implement` can execute tracks concurrently via parallel subagents without re-auditing. Shared coordination points are explicitly marked.

### Setup & Foundation (Shared Strings, BuildConfig, Shared Models)
- `app/build.gradle.kts:236-248` — Add `buildConfigField("boolean", "FDROID_RATING_ENABLED", "false")` to `foss` flavor (and default/nonfoss as needed) mirroring `AMAZON_RATING_ENABLED`.
- `app/src/main/res/values/strings.xml` — Add all new string resources for:
  - Storage Indexer refresh (`storage_indexer_refresh_now`, `storage_indexer_refresh_now_subtitle`, `storage_indexer_refresh_all`, `storage_indexer_already_running`, `storage_indexer_no_indexed_volumes`, `storage_indexer_refresh_complete`)
  - Tool Shortcuts (`tool_pin_to_main_menu`, `tool_unpin_from_main_menu`, `tool_pinned_toast`, `tool_unpinned_toast`, `tool_open`, `main_menu_category_tools`)
  - Settings About & Support section (`settings_section_about_support`, search tags)
  - Missing & extracted `contentDescription` tooltip strings (33 extracted English labels + missing Smart Sort reset, Slideshow, Twin Player, Text/Spreadsheet search, FAB labels)
- `app/src/foss/res/values/strings.xml:19-21` — Add `rating_unavailable_fdroid_msg` placeholder string; if `rate_us_screen_body_foss`, `rate_us_button_play_foss`, or `about_rate_subtitle` are modified, **delete those keys from `app/src/foss/res/values-pl/strings.xml:19-21`** per AGENTS.md rule.

---

### Track A — Storage Indexer Manual Refresh (Feature 1)
- **Owned files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/FileIndexingService.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/IndexingRepository.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/IndexingManager.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/StorageIndexerActivity.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/StorageIndexDetailActivity.kt`
  - `app/src/main/res/layout/activity_storage_indexer.xml`
  - `app/src/main/res/layout/activity_storage_indexer_tv.xml`
  - `app/src/main/res/layout/activity_storage_index_detail.xml`
  - `app/src/main/res/layout/activity_storage_index_detail_tv.xml`
- **Audit findings & exact fixes:**
  - `FileIndexingService.kt:558` (`clearIndexForStorage`) launches async delete on `serviceScope` without suspending — calling it before `startFirstTimeIndex` races -> Add `refreshStorageIndex(storageId, storagePath, storageType)` on `FileIndexingService` (and expose via `IndexingManager.startManualRefresh(...)`) that runs `firstTimeFullIndex(...)` followed by `reconcileDeletedEntries(...)` on the same job, emitting `IndexingProgressListener` callbacks cleanly.
  - `IndexingRepository.kt:55,364` — `reconcilingStorages` is private and omitted from `isIndexing(storageId)` -> Include `reconcilingStorages.contains(storageId)` in `isIndexing(storageId)` so manual refresh never collides with startup/worker reconciliation.
  - `StorageIndexDetailActivity.kt:38-175` & `activity_storage_index_detail[_tv].xml` — Currently only has `cardDeleteRecords` under Maintenance -> Add `cardRefreshIndex` ("Refresh Index") above `cardDeleteRecords`, guard with `isIndexing(storageId)`, run `IndexingManager.startManualRefresh(...)` with `IndexingUiHelper.showIndexingProgressDialog(...)`, and reload stats on completion (staying on the screen).
  - `StorageIndexerActivity.kt:1-464` & `activity_storage_indexer[_tv].xml` — Add an **"Index Now" / "Refresh Index"** button in the hub card/header that opens a UFMStandard glass selection dialog listing **All Storages** plus each available detected storage volume, then indexes/refreshes the chosen volume(s) with live progress dialog and refreshes adapter counts on completion.

---

### Track B — Tool Shortcuts: Pin Individual Tools to Main Menu (Feature 2)
- **Owned files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolLauncher.kt` *(new)*
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolPreferencesManager.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/hub/ToolsHubActivity.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/hub/ToolsHubAdapter.kt`
  - `app/src/main/res/layout/item_tool_card.xml`
  - `app/src/main/res/layout/item_tool_card_tv.xml`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageItem.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt` *(coordinate dynamic tooltip lines 2404-2466, 7300-7308 with Track F)*
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/MainMenuViewModeManager.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAdapter.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileOrderManager.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/CustomTileActivity.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageTileActionHandler.kt`
- **Audit findings & exact fixes:**
  - `ToolsHubActivity.kt:336-429` — `launchTool()` is private with 40-tool `when` dispatch -> Extract to `ToolLauncher.buildIntent()` & `ToolLauncher.launch()` (recording recent tool use and TV toast for `IMG_REMOVE_LOCATION`).
  - `ToolPreferencesManager.kt` — `tools_hub_prefs` is already backed up in `SettingsBackupManager.kt:346,786` -> Add `KEY_PINNED_TOOLS = "pinned_tool_ids"` JSON array persistence (`getPinnedToolIds`, `isToolPinned`, `pinTool`, `unpinTool`, `togglePinTool`, `TILE_ID_PREFIX = "tool_shortcut_"`).
  - `item_tool_card.xml` / `item_tool_card_tv.xml` & `ToolsHubAdapter.kt` — Add `isPinned: Boolean` to `ToolsHubRow.ToolCard`. Mobile: add pin toggle button (`ic_canvas_pin` / pin drawable) + long-press; TV: add non-focusable pin badge + long-press OK / Menu dialog.
  - `StorageItem.kt:61,105-116,123-133` — Add `isToolShortcutTile: Boolean = false`, `toolId: String? = null`; include in `isHideable`, exclude in `isActualStorage`.
  - `StorageBrowserActivity.kt:526-690, 3128-3142, 3148-3320, 4476-4510, 5142-5215, 5795` — Add `buildPinnedToolTiles(context, isTv)` (filtering out `UTIL_SCANNER` on TV) to both `buildAllKnownTiles()` and `loadStorageVolumes()` (inside `if (showFeatureTiles)`); exclude from `filterForTileIconPicker()`; dispatch in `onStorageTileClicked()`; unpin with Undo in `hideTile()` + `showTvEditOptionsMenu()`.
  - `MainMenuViewModeManager.kt:16-24, 108-115, 160-197` — Add `const val CATEGORY_TOOLS = "category_tools"`, include it in `DEFAULT_CATEGORY_ORDER` (right after `CATEGORY_UTILITIES`), insert it after `CATEGORY_UTILITIES` in `mergeCategoryOrder(...)` for existing saved orders, and default `isCategoryExpanded` to `true` for `CATEGORY_TOOLS`.
  - `StorageAdapter.kt:212-253, 375-420, 1949, 2206` & `TileOrderManager.kt:41-50` — Add `item.isToolShortcutTile` to `isFeatureTile`, route `defaultCategoryForTile` to `MainMenuViewModeManager.CATEGORY_TOOLS`, register `CATEGORY_TOOLS` in `allCategoriesInfo` (`R.string.main_menu_category_tools` + tools icon; automatically hidden at line 415 whenever `groupItems.isEmpty()`), and include `isToolShortcutTile` in `isSpecialTile`.
  - `CustomTileActivity.kt:480-520` & `StorageTileActionHandler.kt:26-50` — Dispatch `item.isToolShortcutTile -> ToolLauncher.launch(...)`.

---

### Track C — F-Droid Rate Link Placeholder & Settings Accessibility (Features 3 & 4)
- **Owned files:**
  - `app/src/foss/java/za/kilowatch/ultimatefilemanager/util/ReviewHelper.kt`
  - `app/src/foss/java/za/kilowatch/ultimatefilemanager/settings/RateUsActivity.kt`
  - `app/src/foss/res/layout/activity_rate_us.xml`
  - `app/src/foss/res/layout/activity_rate_us_tv.xml`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/util/ReviewUiHelper.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt` *(coordinate `SwitchMaterial` → `MaterialSwitch` migration with Track D)*
  - `app/src/main/res/layout/activity_settings.xml` *(coordinate `SwitchMaterial` → `MaterialSwitch` + 7 `btnEditPreset*` `contentDescription` fixes with Tracks D & F)*
  - `app/src/main/res/layout/activity_settings_tv.xml` *(coordinate `SwitchMaterial` → `MaterialSwitch` with Track D)*
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/support/SupportActivity.kt`
- **Audit findings & exact fixes:**
  - `app/src/foss/.../ReviewHelper.kt:14-36` — Launches `https://f-droid.org/packages/$packageName` (404) -> Guard with `if (!BuildConfig.FDROID_RATING_ENABLED)` and show `R.string.rating_unavailable_fdroid_msg` Toast/notice.
  - `app/src/foss/.../RateUsActivity.kt:79-86` & `ReviewUiHelper.kt:51-73` — Add `BuildConfig.IS_FOSS` branch in `ReviewUiHelper` (avoid "Rate on Google Play" text and respect `FDROID_RATING_ENABLED` placeholder).
  - `activity_settings.xml` (around L6575) & `activity_settings_tv.xml` (around L3948) — Add `layoutSectionAboutSupport` (`headerAboutSupport` + `cardGroupAboutSupport`) with 6 rows: `cardAbout`, `cardFuelDev`, `cardReportBug`, `cardHelpSupport`, `cardRateUs`, `cardLegal`, following the exact `sectionView -> MaterialCardView -> LinearLayout -> row` hierarchy so `attachTvSettingsRowFocus` and `filterSettings` work automatically.
  - `SettingsActivity.kt` — Wire click listeners for all 6 rows (including Amazon `AMAZON_IAP_ENABLED` guard on `cardFuelDev`, and `EXTRA_INITIAL_FORM = "bug"` on `cardReportBug`) and register card icons in `applySettingsCardIcons()` (lines 2954-3014).
  - `SupportActivity.kt:109` — Add `const val EXTRA_INITIAL_FORM = "extra_initial_form"` and auto-invoke `showForm(initialForm)` in `onCreate` when provided.

---

### Track D — UI Consistency: Activity Layouts & Settings Switches → `MaterialSwitch` (Feature 5, Part A)
- **Owned files:**
  - **Option CheckBox → `MaterialSwitch` (15 XML + 8 Kotlin files — 27 occurrences):**
    - `activity_auto_backup[_tv].xml` (`chkBackupSettings`, `chkBackupTheme`, + remove `app:thumbTint` outlier at `_tv:196`) + `AutoBackupActivity.kt:46-47`
    - `activity_empty_folder_cleaner[_tv].xml` (`checkIncludeNomedia`, `checkProtectStandard`) + `EmptyFolderCleanerActivity.kt:68-69`
    - `activity_network_share_edit[_tv].xml` (`cbUseKeychain`, `cbFtpAllowInsecureTls`) + `NetworkShareEditActivity.kt:119,147`
    - `activity_webdav_setup[_tv].xml` (`cbAllowInsecureTls`) + `WebDavSetupActivity.kt:120` (already `CompoundButton?`)
    - `activity_support[_tv].xml` (`chkRememberEmail`) + `SupportActivity.kt:162,306,572` *(coordinate with Track C)*
    - `activity_gif_creator[_tv].xml` (`chkResize`) + `GifCreatorActivity.kt:116`
    - `activity_image_compress[_tv].xml` (`chkExactSize`, `chkTargetUnitMb`, `chkResize`, `chkLockAspect`) + `ImageCompressActivity.kt:53-58,113`
    - `activity_video_tools.xml:222` (`chkMuteAudio` — align with `activity_video_tools_tv.xml:246`) + `VideoToolsActivity.kt:143`
  - **`SwitchMaterial` → `MaterialSwitch` (21 activity XML files — 109 occurrences + Kotlin bindings):**
    - `activity_settings[_tv].xml` (50 — coordinate with Track C), `activity_media_player_settings[_tv].xml` (17), `activity_download_settings[_tv].xml` (12 + fix TV row focus at `_tv:199-326`), `activity_list_metadata_settings[_tv].xml` (10), `activity_file_server_tiles.xml` (3), `activity_keyboard_shortcuts.xml` (3), `activity_local_thumbnails[_tv].xml` (4), `activity_network_thumbnails[_tv].xml` (4), `activity_auto_backup[_tv].xml` (2), `activity_download_manager[_tv].xml` (2), `activity_file_tags_settings.xml` (1), `activity_floating_bar_manage.xml` (1).
  - **TV Direct-Focus Switch Fixes (existing `MaterialSwitch`):**
    - `activity_advanced_sync_edit_tv.xml:312,898,908,1033,1059,1070` & `activity_sync_edit_tv.xml:512` — wrap in focusable TV rows with `focusable="false" clickable="false"` on the switch.
  - **Explicitly Unchanged (Multi-Select Checklists):**
    - `activity_exif_tools[_tv].xml` (10 `chkClean*`), `activity_smart_sort_config.xml` (17), `activity_smart_sort_tv.xml` (17).

---

### Track E — UI Consistency: Dialogs, BottomSheets, Item Layouts & Programmatic Kotlin → `MaterialSwitch` (Feature 5, Part B)
- **Owned files:**
  - **Option CheckBox → `MaterialSwitch` in Dialog XML (14 files — 17 occurrences + Kotlin bindings):**
    - `dialog_archive_options_tv.xml:175,229` (`switchPassword`, `switchUseCurrentFolder` — `ArchiveOptionsDialog.kt` already uses `CompoundButton`)
    - `dialog_background_conflict.xml:69` (`cbApplyAll`), `dialog_conflict_mobile.xml:116` (`chkApplyToAll`)
    - `dialog_convert_pdf[_tv].xml:61,37` (`chkPassword`)
    - `dialog_duplicate_strategy[_tv].xml:242,262` (`checkRememberStrategy`)
    - `dialog_file_delete_confirm[_tv].xml:71,66` (`cbDeletePermanent`)
    - `dialog_saf_file_action[_tv].xml:59,53` (`chkRemember`)
    - `dialog_ufm_decrypt_prompt[_tv].xml:84,85` (`chkUnencrypt`)
    - `dialog_ufm_encrypt_options[_tv].xml:146,152` (`chkDeleteOriginals`)
    - `dialog_volume_guidance.xml:55` (`cbDontShowAgain`)
  - **Programmatic Kotlin Option CheckBoxes → `MaterialSwitch` (6 files — 6 occurrences):**
    - `checksum/ChecksumDialogFragment.kt:254` (`cbDontAsk`)
    - `network/NetworkBrowserActivity.kt:6730` (`checkbox`)
    - `network/NetworkFileOpener.kt:211` (`checkbox`)
    - `viewer/FileViewerRouter.kt:556` (`checkbox`)
    - `smartsort/SmartSortSheet.kt:553` (`chkEnabled`)
    - `smartsort/SmartSortTvActivity.kt:510` (`chk`)
  - **`SwitchCompat` (4) & `SwitchMaterial` (25) → `MaterialSwitch` in Non-Activity XML + Kotlin bindings:**
    - `dialog_create_custom_tile[_tv].xml:126,124`, `dialog_subtitle_style[_tv].xml:348,367` (+ fix TV focus row on `dialog_subtitle_style_tv.xml:367` and `dialog_bookmark_create_group_tv.xml:112`)
    - `bottom_sheet_record_screen.xml:125`, `dialog_archive_options.xml:188,254`, `dialog_batch_download[_tv].xml:71,74`, `dialog_direct_download[_tv].xml:331,341`, `dialog_download_scheduler[_tv].xml:26,62,26,66`, `dialog_download_speed_limit[_tv].xml:26,26`, `dialog_flat_view_settings[_tv].xml:102,158,94,149`, `item_extract_apk_toggle_card_tv.xml:68`, `item_extract_apk_toggle_row.xml:62`, `item_file.xml:225`, `item_file_tv.xml:159`, `item_toolbar_icon*.xml` (4 files).
  - **Explicitly Unchanged:**
    - Legal consent: `dialog_download_legal_gate[_tv].xml:248`, `PolicyViewBuilder.kt:472`.
    - Multi-select checkboxes: `bottom_sheet_tag_diff.xml:103`, `dialog_search_filter_type[_tv].xml` (12), and all 32 `item_*.xml` selection checkboxes.

---

### Track F — Icon Tooltips Infrastructure & XML Accessibility Cleanup (Feature 6)
- **Owned files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/IconTooltipHelper.kt` *(new)*
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt` *(hook at ~L398)*
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/FloatingQuickActionBar.kt` *(L445)*
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabAdapter.kt` *(`btnTabClose`, `btnAddTab`)*
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` *(L5329 programmatic extra action button)*
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/UfmDialogHelper.kt` & standalone AlertDialogs with icon buttons (`dialog_remote_tv_folder_picker`, `dialog_remote_device_row`, `dialog_torrent_download`, `dialog_server_guide`, `dialog_create_custom_tile_tv`)
  - Dynamic `contentDescription` + tooltip sync sites: `FileBrowserActivity.kt:4427`, `FileBrowserFragment.kt:3076`, `NetworkBrowserActivity.kt:3670`, `NetworkBrowserFragment.kt:2194`, `TabbedBrowserActivity.kt:2540`, `StorageBrowserActivity.kt:2404-2466,7300-7308` *(coordinate with Track B)*
  - **Primary XML fixes:**
    - `activity_storage_browser.xml:339-350,413,424` (`btnDismissTipJar` wrapper, `btnToggleGrid`/`btnToggleList` TalkBack CD — tooltips skipped due to `isLongClickable`)
    - `activity_storage_browser_tv.xml:85,96,108` (`btnToggleGrid`, `btnToggleList`, `btnManageTiles`)
    - `activity_settings.xml:955-1366` (7 `btnEditPreset*` wrapper CD fixes — coordinate with Track C/D)
  - **Secondary XML accessibility & hardcoded-string cleanup (52 files / 132 missing or `@null` buttons + 33 hardcoded English labels):**
    - Smart Sort reset buttons (54 `@null` across `activity_smart_sort_config.xml`, `activity_smart_sort_tv.xml`, `sheet_smart_sort.xml`)
    - Media viewers/players (38 missing across `activity_slideshow[_tv].xml`, `fragment_twin_player[_tv].xml`, `activity_text_viewer[_tv].xml`, `activity_spreadsheet_viewer[_tv].xml`, `activity_ufm_player.xml`, `activity_zip_viewer.xml`, `activity_media_gallery[_tv].xml`, `activity_swipe_cleaner_review.xml`, `view_swipe_cleaner_overlay.xml`)
    - Secondary activities & FABs (32 missing/`@null` across `activity_default_apps_tv`, `activity_saf_picker_tv`, `activity_terminal_tv`, `activity_icon_customization[_tv]`, `activity_icon_pack_export[_tv]`, `activity_icon_pack_import[_tv]`, `activity_icon_picker_tv`, `activity_dropbox_manual_code_auth_tv`, `activity_saf_info_tv`, `activity_add_online_storage_tv`, `activity_rclone_provider_tv`, `activity_storage_analyzer[_tv]`, `activity_folder_duplicate_finder`, `activity_folder_large_files`, `activity_empty_folder_cleaner`, `activity_sync_manager`, `activity_advanced_sync`, `activity_server_host`, `activity_flat_view`, `activity_recent_files`, `activity_security_unlock`, `activity_share_receiver_tv`, `fragment_app_browser`, `fragment_app_browser_twin`, `activity_tools_hub`)
    - Dialogs & list items (`dialog_server_guide[_tv]`, `item_elevated_manager[_tv]`, `item_manage_favorite`, `item_storage_rename`)
    - Hardcoded English `contentDescription` extraction (`activity_tv_remote`, `layout_tv_remote_media`, `activity_ufm_player_tv`, `dialog_apk_certificate`, `dialog_file_properties`, `dialog_torrent_download`, `item_download_transfer[_tv]`, `item_remote_download_transfer`, `item_torrent_folder`).
