# Implementation Plan: Reliable Recent Files Refresh Fix & Custom Canvas Mode Support (Mobile)

## Goals
Implement the updated [spec.md](file:///F:/Share/UFM/.plans/spec.md) for GitHub Issue #100:
1. **Fix the stuck *"Loading recent files…"* bug & guarantee reliable refresh on every Main Menu return:** Eliminate the `Lifecycle.State.RESUMED` early-return bug inside `StorageBrowserActivity.onResume()`, fix the `repeatOnLifecycle(RESUMED)` vs. `refresh()` race, and prevent silent `notifyItemChanged` drops in `StorageAdapter`.
2. **Add Custom Canvas mode support (`CanvasCardType.RECENT_FILES`):** Deliver a movable, resizable (`4×2` default; `4×2` and `2×2` allowed), stylable bento **Recent Files** card on Mobile Custom Canvas that shares the exact same `RecentsSettingsManager` toggle, custom count (`1`–`200`, default `5`), live `HomeRecentFilesState`, async thumbnails/fallback icons, tap-to-open action, *"View all"* action, and empty/permission/tracking-disabled states as Modern Categorized mode.
3. **Preserve strict Mobile-only isolation & backward compatibility:** Keep Android TV untouched, keep `CanvasState.CURRENT_SCHEMA_VERSION = 1` for backward-compatible presets/backups, and sync all new/updated strings across all 18 locales.

---

## Architecture Overview

```
RecentsSettingsManager (ufm_recents_prefs — already in SettingsBackupManager)
   ├── KEY_ENABLED (existing, default true)
   ├── KEY_SHOW_ON_HOME_PAGE (existing, default false)
   ├── KEY_HOME_PAGE_COUNT (existing, Int, default 5, clamped 1..200)
   └── KEY_CANVAS_CARD_REMOVED (new, default false — reset on Settings toggle ON / Add Card)
            │
            ▼
StorageBrowserActivity (Mobile, !isTv, !isAnyPickerMode)
   ├── Tracks isActivityResumed (true in onResume BEFORE applyViewMode; false in onPause)
   ├── shouldShowHomeRecentFiles() -> true for MODERN_CATEGORIZED or CUSTOM_CANVAS when enabled
   ├── Single source of truth: currentHomeRecentFilesState + shared HomeRecentFilesCallbacks
   ├── Observes RecentsRepository.observeRecentFiles(limit) via repeatOnLifecycle(STARTED)
   ├── Triggers lightweight RecentsRepository.refresh(forceFullScan) on EVERY onResume()
   └── dispatchHomeRecentFilesState(state)
            ├──► StorageAdapter.updateHomeRecentFilesState(state)         [Modern Categorized]
            └──► CustomCanvasController.updateHomeRecentFilesState(state) [Custom Canvas]
                        │
                        ▼
                 CustomCanvasCardBinder (CanvasCardType.RECENT_FILES)
                    ├── Inflates item_canvas_card_recent_files.xml (glass/contrast styled)
                    ├── Ready: scrollable RecyclerView (HomeRecentFilesListAdapter) + "View all"
                    ├── Loading / Empty / Permission / TrackingDisabled: inline status + action
                    └── In-place state updates (no full canvas rebuild, preserves scroll position)
```

### Root Cause Summary (Stuck on *"Loading recent files…"*)
1. **Primary cause (`StorageBrowserActivity.kt:7559`):** `onResume()` calls `applyViewMode()` → `syncHomeRecentFilesLifecycle()`, which checked `if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return`. In Android `AppCompatActivity`, `lifecycle.currentState` is still `Lifecycle.State.STARTED` throughout `onResume()` (advancing to `RESUMED` only after `onPostResume()`), so `syncHomeRecentFilesLifecycle()` returned early 100% of the time—leaving `homeRecentsObserveJob`, `homeRecentsRefreshJob`, and `homeRecentsWatcher` unstarted and the UI permanently stuck on `"Loading recent files…"`.
2. **Secondary race (`StorageBrowserActivity.kt:7590, 7650`):** `repeatOnLifecycle(Lifecycle.State.RESUMED)` delayed Room collection until after `onPostResume()`, while `triggerHomeRecentsRefresh` ran immediately and its `finally` block checked `Lifecycle.State.RESUMED`, risking `homeRecentsIsInitialLoading` never clearing to `false` when the DB was empty.
3. **Subtle drop (`StorageAdapter.kt:120–128`):** If `rv.isComputingLayout` remained true when `rv.post { dispatchChange() }` ran, `notifyItemChanged` swallowed `IllegalStateException` without falling back to `safeNotifyDataSetChanged()`.

### Key Architectural Decisions
1. **Explicit `isActivityResumed` Lifecycle Guard + `repeatOnLifecycle(STARTED)`:**
   - Set `isActivityResumed = true` at the top of `StorageBrowserActivity.onResume()` (before `applyViewMode()`) and `isActivityResumed = false` at the top of `onPause()` (before `stopHomeRecentFilesSync()`).
   - Gate `syncHomeRecentFilesLifecycle()`, `RecentsChangeWatcher`, `triggerHomeRecentsRefresh` `finally`, and `homeRecentsReadPermissionLauncher` on `isActivityResumed` (still preventing `onCreate()` cold-start and post-`onPause()` animated `applyViewMode` restarts).
   - Collect `observeRecentFiles` inside `repeatOnLifecycle(Lifecycle.State.STARTED)` so collection begins immediately in `onResume()` and stops cleanly in `onPause()`.
   - Always call `triggerHomeRecentsRefresh(...)` on every `onResume()` when enabled so returning from any screen/app refreshes the list.
2. **Single Shared State & Callbacks Hub (`HomeRecentFilesCallbacks`):**
   - Introduce `HomeRecentFilesCallbacks` in `HomeRecentFilesState.kt` (plain Kotlin data class with 4 lambdas, zero Android `Log`).
   - Hold `currentHomeRecentFilesState` in `StorageBrowserActivity` and dispatch to both `storageAdapter` and `customCanvasController` via `dispatchHomeRecentFilesState(...)`.
3. **Custom Canvas `CanvasCardType.RECENT_FILES` & Edit-Mode Touch Isolation:**
   - Add `CanvasCardType.RECENT_FILES` (`allowedSizes = [S2x2, S4x2]`, `defaultSize = S4x2`) while keeping `CanvasState.CURRENT_SCHEMA_VERSION = 1` so older versions gracefully skip unknown card types via `CanvasCard.fromJson`.
   - In `CustomCanvasView.kt`, wrap each bound `cardView` inside a lightweight `CardContentHost(context, interceptAll = editMode)` `FrameLayout` so in **Edit Mode**, touches never leak into the card's inner `RecyclerView` or buttons (bubbling cleanly to `wrapper`'s drag listener while sibling overlay buttons work normally), and in **Normal Mode**, scrolling and tapping inside the `RECENT_FILES` card work naturally.
   - Inside `item_canvas_card_recent_files.xml`, attach the same directional `OnItemTouchListener` on `recyclerCanvasRecentFiles` (`parent?.requestDisallowInterceptTouchEvent(canScrollInDirection)`) so vertical scrolling inside the card works smoothly inside `canvasScrollView` (`NestedScrollView`) and hands off cleanly at top/bottom edges.
4. **Canvas Visibility & Auto-Placement Semantics:**
   - When `RecentsSettingsManager.isShowOnHomePageEnabled(context)` is `false`: `CustomCanvasController.renderGrid()` filters out `CanvasCardType.RECENT_FILES` from rendered cards while preserving its saved entry (position/size/style) in `state.cards`.
   - When `isShowOnHomePageEnabled` is `true` and `state.cards` has no `RECENT_FILES` card and `!RecentsSettingsManager.isCanvasCardRemoved(context)`: auto-insert a `4×2` `RECENT_FILES` card directly after the first `STORAGE_BAR` card (or at index 0) and persist.
   - Deleting the `RECENT_FILES` card in Edit Mode removes it from `state.cards` and sets `setCanvasCardRemoved(context, true)` (without disabling Modern Categorized); toggling the setting ON in Settings or adding the card via **Add Card** resets `setCanvasCardRemoved(context, false)` (and **Add Card** also enables `setShowOnHomePageEnabled(context, true)` + notifies `StorageBrowserActivity` to start live syncing immediately).
5. **Adaptive Contrast Inside Custom Canvas Card:**
   - Support optional `primaryTextColor: Int?` / `secondaryTextColor: Int?` overrides on `bindHomeRecentFileViews` and `HomeRecentFilesListAdapter` so rows inside a Custom Canvas card inherit `CustomCanvasCardBinder.resolveTextColor(globalStyle)` (matching the wallpaper's Light/Dark/Auto contrast mode!).

---

## Files to Create

### `app/src/main/res/layout/item_canvas_card_recent_files.xml` — Custom Canvas bento card layout for `RECENT_FILES`
- **What:** Full bento card layout with root `MaterialCardView` (`@+id/canvasCardSurface`), compact header (`ic_history`, `@+id/txtCanvasRecentTitle`, `@+id/txtCanvasRecentCount`, `@+id/btnCanvasRecentViewAll`), and body container holding `@+id/recyclerCanvasRecentFiles` (`android:scrollbars="vertical"`, `android:fadeScrollbars="true"`, `clipToPadding="false"`) plus `@+id/layoutCanvasRecentStatus` (`progressHomeRecents`, `txtHomeRecentStatusMessage`, `btnHomeRecentAction`).
- **Key details:** Follows `UFMStandard` scrollbars and `48dp` minimum touch targets on `btnHomeRecentAction` / `btnCanvasRecentViewAll`.

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/HomeRecentFilesState.kt` — Add shared layout-mode helper
- **What:** Add pure helper `fun isHomeRecentFilesSupportedMode(mode: MainMenuViewModeManager.ViewMode): Boolean = (mode == MainMenuViewModeManager.ViewMode.MODERN_CATEGORIZED || mode == MainMenuViewModeManager.ViewMode.CUSTOM_CANVAS)` (plain-JVM testable, single source of truth shared by `StorageBrowserActivity`, `SettingsActivity`, and `StorageIndexerActivity`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/StorageIndexerActivity.kt` — Gate settings rows by Main Menu Layout
- **What:** Hide both the toggle row and the dependent count row (along with their dividers) whenever `isTv || !isHomeRecentFilesSupportedMode(MainMenuViewModeManager.loadViewMode(this))`.
- **Key details:**
  - In `SettingsActivity.refreshHomeRecentFilesSettingsUi(updateOriginalVisibilities)`:
    - Compute `val supportedLayout = isHomeRecentFilesSupportedMode(MainMenuViewModeManager.loadViewMode(this))`.
    - `toggleVisibility = if (supportedLayout) View.VISIBLE else View.GONE` for `dividerHomeRecentFiles` & `cardHomeRecentFiles`.
    - `countVisibility = if (supportedLayout && showOnHome) View.VISIBLE else View.GONE` for `dividerHomeRecentFilesCount` & `cardHomeRecentFilesCount`.
    - Record all 4 views in `originalVisibilities` when `updateOriginalVisibilities == true` (including in `onResume()` after returning from `MainMenuViewModeActivity`), and re-run `filterSettings(activeQuery)` if a search query is active so hidden rows never appear in Settings Search.
  - In `StorageIndexerActivity.refreshHomeRecentFilesIndexerUi()`:
    - Apply the exact same `supportedLayout` gate to `dividerHomeRecentFilesIndexer`, `rowHomeRecentFilesToggle`, `dividerHomeRecentFilesCountIndexer`, and `rowHomeRecentFilesCount` (called in `onCreate()` and `onResume()`).
  - Switching to Classic List or Classic Grid hides the UI rows without overwriting the saved `recents_show_on_home_page` / `recents_home_page_count` values.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/recents/RecentsSettingsManager.kt` — Track canvas card manual removal
- **What:** Add `KEY_CANVAS_CARD_REMOVED = "recents_canvas_card_removed"` (default `false`) with `isCanvasCardRemoved(context)` and `setCanvasCardRemoved(context, removed)`. In `setShowOnHomePageEnabled(context, enabled)`, reset `KEY_CANVAS_CARD_REMOVED` to `false` when `enabled == true` so re-enabling in Settings always restores the card in Custom Canvas.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/HomeRecentFilesListAdapter.kt` — Adaptive text colors + shared callbacks holder
- **What:**
  - Define `data class HomeRecentFilesCallbacks(...)` here (keeps `HomeRecentFilesState.kt` 100% pure JVM).
  - Add optional `primaryTextColor: Int? = null` and `secondaryTextColor: Int? = null` parameters to `bindHomeRecentFileViews(...)` and `HomeRecentFilesListAdapter` so Custom Canvas cards render with adaptive wallpaper contrast while Modern Categorized keeps default `@color/mobile_card_text_primary` / `@color/mobile_card_text_secondary`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAdapter.kt` — Eliminate silent `notifyItemChanged` drop
- **What:** In `updateHomeRecentFilesState()` (`L120–139`), if `rv.isComputingLayout` is still true inside `rv.post { dispatchChange() }` or `notifyItemChanged` throws `IllegalStateException`, fall back to `safeNotifyDataSetChanged()` instead of silently dropping the update.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt` — Fix stuck loading bug, refresh on every return, & feed Custom Canvas
- **What:**
  - Add `private var isActivityResumed: Boolean = false` and `private var currentHomeRecentFilesState: HomeRecentFilesState = HomeRecentFilesState.Loading`.
  - Set `isActivityResumed = true` in `onResume()` (before `applyViewMode()`) and `isActivityResumed = false` in `onPause()` (before `stopHomeRecentFilesSync()`).
  - Create shared `homeRecentFilesCallbacks` once and wire into both `storageAdapter` (`setupViews()`) and `CustomCanvasController` (`ensureCustomCanvasController()`, also passing `onHomeRecentSettingChanged = { syncHomeRecentFilesLifecycle(forceRefresh = true) }`).
  - Update `shouldShowHomeRecentFiles()` to return `true` for BOTH `ViewMode.MODERN_CATEGORIZED` and `ViewMode.CUSTOM_CANVAS` when `!isTv && !isAnyPickerMode && RecentsSettingsManager.isShowOnHomePageEnabled(this)`.
  - Replace all `lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)` gates in `syncHomeRecentFilesLifecycle()`, `RecentsChangeWatcher`, `triggerHomeRecentsRefresh`, and `homeRecentsReadPermissionLauncher` with `isActivityResumed`.
  - Change `lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED)` to `lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED)` so Room collection starts immediately in `onResume()`.
  - Route all state updates through `dispatchHomeRecentFilesState(newState)` → updates `currentHomeRecentFilesState`, `storageAdapter.updateHomeRecentFilesState(newState)`, and `customCanvasController?.updateHomeRecentFilesState(newState)`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/canvas/CanvasModels.kt` — Add `CanvasCardType.RECENT_FILES`
- **What:** Add `RECENT_FILES` enum value with `allowedSizes() = listOf(S2x2, S4x2)` and `defaultSize() = S4x2`. Keep `CURRENT_SCHEMA_VERSION = 1`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/canvas/CanvasPresetCodec.kt` — Handle `RECENT_FILES` in preset export/import
- **What:** Add `CanvasCardType.RECENT_FILES -> "Recent Files"` in `redactSensitiveData()` (`L139–145`) and `CanvasCardType.RECENT_FILES -> true` in `buildImportPreview()` (`L281–296`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/canvas/CustomCanvasCardBinder.kt` — Bind & live-update `RECENT_FILES` card
- **What:**
  - Store `var homeRecentFilesState: HomeRecentFilesState = HomeRecentFilesState.Loading`, `var homeRecentFilesCallbacks: HomeRecentFilesCallbacks? = null`, and `private val activeRecentCardBindings = mutableListOf<RecentCardBinding>()` (cleared + thumbnails cancelled in `cancelActiveLoads()`).
  - Add `CanvasCardType.RECENT_FILES` branches in `bindCard()`, `isCardTargetMissing()` (`false`), and `editorKeyFor()` (`"canvas_card_${card.id}"`).
  - Implement `bindRecentFilesCard(...)` inflating `item_canvas_card_recent_files.xml`, applying `applySurfaceStyle` + `applyTileColorSurface` + adaptive `resolveTextColor(globalStyle)`, wiring directional touch intercept on `recyclerCanvasRecentFiles`, and rendering `Ready` / `Loading` / `Empty` / `PermissionRequired` / `TrackingDisabled`.
  - Add `fun updateHomeRecentFilesState(state: HomeRecentFilesState)` to re-bind active `RECENT_FILES` cards in place (`submitList` on existing `HomeRecentFilesListAdapter` without rebuilding the canvas or resetting scroll).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/canvas/CustomCanvasView.kt` — Edit Mode touch interception & Normal Mode interaction
- **What:**
  - Wrap bound `cardView` inside a lightweight `CardContentHost(context, var interceptAll: Boolean)` `FrameLayout` so in Edit Mode (`interceptAll = true`), child `RecyclerView` / buttons cannot swallow drag/select gestures while sibling edit overlay controls (resize, delete, style) still work cleanly.
  - In Normal Mode for `CanvasCardType.RECENT_FILES`, keep long-press on the header/wrapper for entering Edit Mode while letting item rows and *"View all"* / action buttons handle taps directly.

### `app/src/main/res/layout/sheet_canvas_add_card.xml` & `app/src/main/java/za/kilowatch/ultimatefilemanager/canvas/CanvasAddCardSheet.kt` — Add Recent Files card option
- **What:** Add `@+id/btnAddRecentFilesCard` card button in `sheet_canvas_add_card.xml` (using `ic_history`, `@string/canvas_add_recent_files_title`, `@string/canvas_add_recent_files_desc`) and `fun onAddRecentFilesCard()` in `CanvasAddCardSheet.Callback`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/canvas/CustomCanvasController.kt` — Auto-show/hide, live updates, Add Card, Delete & Style handling
- **What:**
  - Accept `homeRecentFilesCallbacks: HomeRecentFilesCallbacks? = null` and `onHomeRecentSettingChanged: (() -> Unit)? = null` in constructor and forward callbacks to `binder`.
  - Expose `fun updateHomeRecentFilesState(recentState: HomeRecentFilesState)` delegating to `binder.updateHomeRecentFilesState(recentState)`.
  - In `refresh()` / `renderGrid()`:
    - When `RecentsSettingsManager.isShowOnHomePageEnabled(activity)` is `true` and no `RECENT_FILES` card exists in `state.cards` and `!RecentsSettingsManager.isCanvasCardRemoved(activity)`, auto-insert a `4×2` `RECENT_FILES` card immediately after the first `STORAGE_BAR` (or index `0`) and persist.
    - When `isShowOnHomePageEnabled` is `false`, filter `card.type == CanvasCardType.RECENT_FILES` out of the rendered card list (without deleting its saved layout slot).
  - In `onAddRecentFilesCard()`: enable `RecentsSettingsManager.setShowOnHomePageEnabled(activity, true)`, clear `setCanvasCardRemoved(activity, false)`, add a `4×2` `RECENT_FILES` card if not already present (or notify if already on canvas), commit, and invoke `onHomeRecentSettingChanged?.invoke()`.
  - When deleting a `RECENT_FILES` card in Edit Mode: set `RecentsSettingsManager.setCanvasCardRemoved(activity, true)`.
  - Handle `CanvasCardType.RECENT_FILES` in `onCardClick()` (open `RecentFilesActivity`), `handleRelink()` (no-op), and `openSelectedTileEditor()` (`R.drawable.ic_history`).

### `app/src/main/res/values/strings.xml` (+ stale translation cleanup) — Update subtitle & add Custom Canvas strings
- **What:**
  - Add new strings: `canvas_add_recent_files_title` (`"Recent Files"`), `canvas_add_recent_files_desc` (`"Live scrollable list of your latest files"`), `canvas_recent_files_already_added` (`"Recent Files card is already on your canvas"`).
  - Update existing `settings_home_recent_files_subtitle` to `"Display recent files on the Main Menu (Modern Categorized and Custom Canvas modes)"` — and per the **String Updates & Translation Cleanup Rule** (`AGENTS.md`), delete `settings_home_recent_files_subtitle` from all non-English `app/src/main/res/values-*/strings.xml` before running `python -u translate_strings.py verify`.

---

## Data Model
- **`ufm_recents_prefs` (`RecentsSettingsManager`):** Adds `recents_canvas_card_removed: Boolean` (default `false`). Automatically included in `SettingsBackupManager`.
- **`custom_canvas_prefs` (`CustomCanvasRepository`):** New `CanvasCardType.RECENT_FILES` serialized in existing `cards` JSON array (`schemaVersion = 1` preserved for backward compatibility). Already included in `SettingsBackupManager`.
- **In-Memory:** Single `currentHomeRecentFilesState: HomeRecentFilesState` in `StorageBrowserActivity`, dispatched to both `StorageAdapter` and `CustomCanvasController`.

---

## Dependencies
- No new third-party dependencies required.

---

## Test Plan
1. **Automated Unit Tests (`.\gradlew.bat testMobileGoogleDebugUnitTest`):**
   - Update `CanvasGridLayoutEngineTest` / `CanvasPresetCodecTest` (and `HomeRecentFilesStateTest`) to verify:
     - `isHomeRecentFilesSupportedMode(...)` returns `true` only for `MODERN_CATEGORIZED` and `CUSTOM_CANVAS`, and `false` for `LIST` and `GRID`.
     - `CanvasCardType.RECENT_FILES` `defaultSize() == S4x2`, `allowedSizes() == [S2x2, S4x2]`, `clampSize()` behavior, and zero-overlap packing.
     - `CanvasPresetCodec.redactSensitiveData` and `buildImportPreview` preserve `RECENT_FILES` cleanly without marking it sensitive or placeholder.
     - `CanvasCard.fromJson` / `toJson` round-trips `RECENT_FILES` accurately.
2. **Build Verification (one variant at a time):**
   - `.\gradlew.bat assembleMobileGoogleDebug -PdevAbi=arm64-v8a`
   - `.\gradlew.bat assembleTvGoogleDebug -PdevAbi=arm64-v8a`
3. **Translation Sync:**
   - Delete modified `settings_home_recent_files_subtitle` from all `values-*/strings.xml`, then run `python -u translate_strings.py verify`.
4. **Manual Verification Checklist:**
   - Enable *Show recent files on home page* in Mobile Settings → return to Main Menu (Modern Categorized) → files load immediately (never stuck on *"Loading recent files…"*).
   - Open a file, modify/create/delete a file externally, or navigate to Settings and back → list refreshes automatically on every return to Main Menu.
   - Switch to **Custom Canvas** mode → Recent Files `4×2` bento card appears automatically below Storage with thumbnails/fallback icons, tap-to-open, smooth scrolling for >5 items, and *"View all"*.
   - Enter Custom Canvas **Edit Mode** → drag, resize (`4×2` / `2×2`), restyle, undo/redo, and delete the Recent Files card; re-add via **Add Card** sheet.
   - Disable toggle in Settings → both Modern Categorized category and Custom Canvas card hide completely; re-enable → both reappear in their saved positions.
   - Verify Android TV shows zero changes.

---

## Risks & Mitigations
- **Nested vertical scroll conflict between `recyclerCanvasRecentFiles` and `canvasScrollView` (`NestedScrollView`):** → **Mitigation:** Directional `OnItemTouchListener` calls `parent?.requestDisallowInterceptTouchEvent(canScrollInDirection)` and releases at top/bottom edges.
- **Edit Mode drag blocked by inner `RecyclerView` / buttons:** → **Mitigation:** `CardContentHost` intercepts all touches on `cardView` when `editMode == true` and lets them bubble to `wrapper`'s drag listener without affecting sibling overlay handles.
- **Older app versions importing a `.ufmcanvas` preset containing `RECENT_FILES`:** → **Mitigation:** Keep `CURRENT_SCHEMA_VERSION = 1`; `CanvasCard.fromJson()` already skips unrecognized `CanvasCardType` entries gracefully.
- **Stale translations on modified `settings_home_recent_files_subtitle`:** → **Mitigation:** Explicitly delete `settings_home_recent_files_subtitle` from all `values-*/strings.xml` before running `python -u translate_strings.py verify`.
