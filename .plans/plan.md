# Implementation Plan: Storage Analyzer Contrast Corrections & `.nomedia` Duplicate Exclusion (Issue #106)

## Goals
Satisfy every requirement and success criterion in [spec.md](file:///F:/Share/UFM/.plans/spec.md):
1. **Mobile Light & Dark Theme Contrast (FR-01, FR-02, FR-03, NFR-01):**
   - Selected **Detection** chips, selected **Min size** chips, and the **Delete All Duplicates** FAB display crisp, high-contrast text (white on blue/red in Light theme, including with Custom Canvas wallpapers; contrast-safe ink on all Dark, AMOLED, Curated Dark, Material You, and Colorblind themes).
   - All filter chips and primary/destructive action buttons across all Storage Analyzer tabs and dialogs maintain WCAG AA contrast in both Light and Dark themes.
2. **Android TV 3-State D-Pad Compliance (FR-06):**
   - Every Storage Analyzer TV tab, filter chip, dropdown, action button, list item, and dialog conforms to the 3-state TV standard (Focused = yellow fill + dark text/icon respecting Colorblind Palette; Selected/Checked unfocused = accent-tinted surface + 2dp accent border + crisp white text; Unfocused = visible frosted glass + bright white text/icon) and is reachable via D-pad.
3. **Unconditional `.nomedia` Duplicate Exclusion (FR-04, FR-05, NFR-02, NFR-03):**
   - `.nomedia` files (case-insensitive, 0-byte or non-empty) are unconditionally excluded across all duplicate detection modes (`Size + Name`, `Content Hash`, `Similar Images`), all Min size filters, and all indexed storage volumes, without hiding `.nomedia` from normal browsing or other tools.
   - Duplicate counts, reclaimable space totals, empty state, and batch delete actions reflect the exclusion cleanly.

---

## Architecture Overview

### 1. Mobile Contrast Fix — Three Root Causes
1. **Stop `ThemeHelper.applyAdaptiveActivityInk()` from clobbering button/FAB/chip text:**
   - **Root cause:** When a Custom Canvas global wallpaper is active (as in Issue #106's screenshot), `UfmApplication.kt:434` triggers `ThemeHelper.applyAdaptiveActivityInk()` (`ThemeHelper.kt:585-706`), which matches `is android.widget.TextView` in both `tintTransparentSubtree()` (`L598`) and `walk()` (`L694`). Because `Button`, `MaterialButton`, `ExtendedFloatingActionButton`, and `Chip` all subclass `TextView`, their text colors are overwritten with `primaryInk` (`#FF111827`) or `secondaryInk` (`#FF374151`) on light wallpapers — turning the blue selected chips and red `Delete All Duplicates` FAB text black while leaving icons white.
   - **Fix:** Skip self-styled button controls (`MaterialButton`, `Chip`, and non-`CompoundButton` `Button` subclasses) in both `tintTransparentSubtree()` and `walk()`, just as `MaterialCardView` is already skipped. `CompoundButton` subclasses (`CheckBox`, `RadioButton`, `Switch`) remain eligible for adaptive ink when placed directly on a transparent wallpaper.
2. **Fix `values-night-v31/themes.xml` missing `colorOnPrimary`:**
   - **Root cause:** `values-night-v31/themes.xml:1-7` overrides `Theme.UltimateFileManager` for API 31+ night mode without repeating `<item name="colorOnPrimary">@color/ufm_on_primary</item>` and `<item name="colorOnPrimaryContainer">@color/ufm_on_primary</item>` from `values-night/themes.xml:4-5`.
   - **Fix:** Add both `colorOnPrimary` and `colorOnPrimaryContainer` items to `values-night-v31/themes.xml` so Android 12+ Dark theme uses proper dark ink on light-pastel `colorPrimary`.
3. **Use theme-aware contrast ink on filled buttons & chips in Storage Analyzer:**
   - Replace hardcoded `Color.WHITE` / `@android:color/white` on `?attr/colorPrimary` buttons/chips (`DuplicateCleanerUiHelper.kt:168`, `fragment_analyzer_list.xml:342-358,523-544`, `dialog_duplicate_strategy.xml:250-262`, `dialog_duplicate_completion.xml:70-81`) with `?attr/colorOnPrimary` (which resolves to `@color/white` in Light theme and dark `@color/ufm_on_primary` in Dark/AMOLED/Curated Dark themes).
   - Fix destructive button `btnDeleteAnyway` in `sheet_duplicate_safety.xml:51-59` (which currently inherits dark `?attr/colorOnPrimary` on red `?attr/ufmStatusError` in Dark themes) and `fabDeleteDuplicates` / `btnDeleteConfirm` to use high-contrast text/icon ink computed from the resolved background color luminance (or `@color/white` where guaranteed dark-red, with Colorblind-safe luminance check in code for `fabDeleteDuplicates`).

### 2. Android TV 3-State D-Pad Compliance
- **TabLayout 3-state text (`activity_storage_analyzer_tv.xml` + `StorageAnalyzerActivity.kt`):** Replace the fragile `OnFocusChangeListener` text-color hack (`L256-282`) that gets overwritten on tab click by `TabView.updateTextAndIcon()`. Use `tabTextColor` = `@color/tv_button_text_selector` (Focused = `?attr/ufmFocusFillText`, Selected & Default = `@color/tv_text_primary`) and ensure `duplicateParentState` / state propagation keeps focused tab text dark on yellow and selected unfocused tab text crisp white on accent surface.
- **TV D-pad navigation to Duplicate Filters & Controls (`StorageAnalyzerActivity.kt:480-496`):** Update `dispatchKeyEvent` (`KEYCODE_DPAD_DOWN` from `tabLayout`) so that on `TAB_DUPLICATES`, focus moves first to the visible filter bar (`layoutDuplicateFilters` -> first focusable chip) or controls card (`btnSelectAllDuplicates`) before the list, rather than jumping straight to `recyclerAnalyzerList`. Add `clipChildren="false"` / `clipToPadding="false"` to the filter `HorizontalScrollView` wrappers so the `-6dp` TV focus glow is not clipped.
- **TV Action Button `iconTint` (`DuplicateCleanerUiHelper.kt:191-208`):** Update `applyTvActionButtonStyle()` to also set `btn.iconTint` to `@color/tv_button_text_selector` (or `@color/selector_tv_danger_button_text` for `danger = true`) so `btnSelectAllDuplicates` and `btnClearSelection` invert their icons to dark on yellow focus instead of staying white/red.
- **TV Delete FAB (`activity_storage_analyzer_tv.xml:150-165`):** Use danger/frosted 3-state styling (`selector_tv_button_danger` or a danger-aware FAB selector) instead of unfocused green `?attr/ufmRiskSafe`, and set `android:focusableInTouchMode="false"`.
- **TV Drive Spinner Dropdown (`StorageAnalyzerActivity.kt:600-603`):** Use a dedicated TV dropdown layout (`item_drive_spinner_tv.xml`) with `selector_tv_button_yellow` + `selector_tv_button_text_yellow` + `selector_tv_icon_tint_yellow` when `isTv == true`.
- **TV Overview, List Items & Dialogs:**
  - `fragment_analyzer_overview_tv.xml:142-167`: Give `layoutUsageSummary` `selector_tv_storage_category_bg` and state-list text color (or remove unnecessary focusability if non-interactive).
  - `StorageAnalyzerActivity.kt:1695-1697`: Do not overwrite `item_category_tv.xml`'s `selector_tv_storage_category_icon_tint` with a static single-color `ColorStateList`.
  - `bg_tv_reindex_option_card.xml`: Add `state_selected="true"` / `state_checked="true"` state (`?attr/ufmFocusAccentSurface` + 2dp `?attr/ufmFocusAccent` border) for 3-state compliance.
  - `dialog_duplicate_strategy_tv.xml`: Add `android:duplicateParentState="true"` on inner `FrameLayout`/`LinearLayout` wrappers inside the three strategy cards, give `checkRememberStrategy` a TV focus background and `tv_button_text_selector`, and fix hero icon tint in `dialog_duplicate_strategy_tv.xml:27` and `dialog_duplicate_completion_tv.xml:27` to use `@color/tv_icon_tint` (crisp white on dark frosted surface) instead of dark `tv_button_focused_yellow_text`.
  - `sheet_duplicate_safety_tv.xml:70-79`: Set `btnCancel` `android:textColor="@color/tv_button_text_selector"` and `android:focusable="true"`.
  - `AnalyzerJunkOldAdapter.kt:55`: Use `@color/tv_text_secondary` when `isTv == true` for section headers.
  - `AnalyzerDuplicateAdapter.kt:253-271` & `AnalyzerRecommendationAdapter.kt:67`: Keep badge text readable when the parent TV row is focused on yellow (using a focused-state `ColorStateList` that switches badge text to `?attr/ufmFocusFillText` on `state_focused`).

### 3. `.nomedia` Unconditional Exclusion — Defense-in-Depth
Apply exclusion at **both** layers while keeping `.nomedia` indexed in `file_index` (so normal browsing, search, and Empty Folder Cleaner remain completely unaffected):
1. **SQL Layer (`FileIndexDao.kt`):** Add `AND LOWER(filename) != '.nomedia'` to all duplicate and image-candidate queries so `.nomedia` rows are never fetched, never grouped, never consume `LIMIT 500` slots, and never trigger Phase-2 full-hash or bitmap decode I/O.
2. **Engine / Pure-Kotlin Layer (`StorageAnalyzerEngine.kt` + `PerceptualImageHasher.kt`):**
   - Add a pure-Kotlin companion helper `StorageAnalyzerEngine.isNomediaFile(filename: String): Boolean` and `StorageAnalyzerEngine.isExcludedDuplicateFile(file: FileIndex): Boolean` (checking `filename.equals(".nomedia", ignoreCase = true)` with basename fallback from `file.path` if `filename` is blank).
   - Filter out excluded files before grouping/hashing in `buildSizeAndNameGroups`, `buildPerceptualImageGroups`, `buildDuplicateGroups`, and `buildDuplicateGroupsForFolder`.
   - Guard `PerceptualImageHasher.isSupportedImage(filename, mimeType)` to return `false` for `.nomedia` even if indexed with an `image/*` MIME type.
   - Extract/expose pure-Kotlin grouping/filtering helpers on `StorageAnalyzerEngine.Companion` (free of `Context`, Room, and `GoRoLog`/`android.util.Log`) so plain JVM JUnit tests in `DuplicateEnhancementsTest.kt` can verify `.nomedia` exclusion directly.

---

## Files to Create
### `app/src/main/res/layout/item_drive_spinner_tv.xml` — TV Drive Spinner dropdown item
- **What:** TV-compliant dropdown row layout for the Storage Analyzer drive selector when `isTv == true`.
- **Key details:** Uses `@drawable/selector_tv_button_yellow`, `@color/selector_tv_button_text_yellow`, and `@color/selector_tv_icon_tint_yellow` with `duplicateParentState="true"`, matching the existing `item_drive_spinner_selected.xml` IDs (`imgDriveIcon`, `txtDriveName`, `txtDriveSpace`).

---

## Files to Modify

### 1. Mobile Theme & Contrast Fixes
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThemeHelper.kt`
- **What:** Prevent `applyAdaptiveActivityInk()` from overwriting text colors on filled/outlined buttons, FABs, and chips.
- **Key details:**
  - In `tintTransparentSubtree(view: View)` (`L593-618`): Add a branch before `is android.widget.TextView` that returns early for `view is com.google.android.material.button.MaterialButton || view is com.google.android.material.chip.Chip || (view is android.widget.Button && view !is android.widget.CompoundButton)`.
  - In `walk(group: ViewGroup, inHeader: Boolean)` (`L694-697`): Exclude the same button/chip types from the `child is android.widget.TextView` branch.

#### `app/src/main/res/values-night-v31/themes.xml`
- **What:** Restore missing `colorOnPrimary` and `colorOnPrimaryContainer` overrides for API 31+ Night mode.
- **Key details:** Add `<item name="colorOnPrimary">@color/ufm_on_primary</item>` and `<item name="colorOnPrimaryContainer">@color/ufm_on_primary</item>` inside `Theme.UltimateFileManager`, matching `values-night/themes.xml:4-5`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/DuplicateCleanerUiHelper.kt`
- **What:** Fix mobile active chip text color and TV action button icon tint.
- **Key details:**
  - In `bindFilterBar()` (`L145-171`): Resolve `?attr/colorOnPrimary` (with luminance contrast fallback against `primaryColor`) instead of hardcoding `Color.WHITE` on line 168.
  - In `applyTvActionButtonStyle()` (`L191-208`): Also set `btn.iconTint` to `@color/tv_button_text_selector` (for `primary` and default) or `@color/selector_tv_danger_button_text` (for `danger = true`).
  - Add a small contrast helper (e.g., `contrastInkForBackground(bgColor: Int): Int` using `ColorUtils.calculateLuminance`) if needed for dynamic Colorblind destructive FAB tinting.

#### `app/src/main/res/layout/fragment_analyzer_list.xml`
- **What:** Fix hardcoded white text/icon on `?attr/colorPrimary` buttons and TV focus glow clipping.
- **Key details:**
  - `btnResetDupFilter` (`L342-358`): Change `android:textColor="@android:color/white"` to `android:textColor="?attr/colorOnPrimary"`.
  - `btnSelectAllDuplicates` (`L523-544`): Change `android:textColor="@android:color/white"` and `app:iconTint="@android:color/white"` to `?attr/colorOnPrimary`.
  - Both filter `HorizontalScrollView`s (`L27`, `L99`): Add `android:clipChildren="false"` and `android:clipToPadding="false"` with small vertical padding so TV `-6dp` focus glow is never clipped.

#### `app/src/main/res/layout/sheet_duplicate_safety.xml`
- **What:** Fix `btnDeleteAnyway` dark text on red background in Dark themes.
- **Key details:** On `btnDeleteAnyway` (`L51-59`), set explicit `android:textColor="@color/white"` (and `app:iconTint="@color/white"` if present) on `app:backgroundTint="?attr/ufmStatusError"`, or compute contrast ink in `DuplicateSafetySheet.kt` for Colorblind palettes.

#### `app/src/main/res/layout/dialog_duplicate_strategy.xml` & `app/src/main/res/layout/dialog_duplicate_completion.xml`
- **What:** Fix hardcoded `@android:color/white` on `?attr/colorPrimary` primary buttons.
- **Key details:**
  - `dialog_duplicate_strategy.xml` (`btnConfirmStrategy`, `L250-262`): Change `android:textColor="@android:color/white"` to `android:textColor="?attr/colorOnPrimary"`.
  - `dialog_duplicate_completion.xml` (`btnCompletionDone`, `L70-81`): Change `android:textColor="@android:color/white"` to `android:textColor="?attr/colorOnPrimary"`.

#### `app/src/main/res/layout/activity_folder_duplicate_finder.xml` & `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FolderDuplicateFinderActivity.kt`
- **What:** Fix contrast on scope toggle buttons and primary filled buttons (per Clarification Q3).
- **Key details:**
  - `activity_folder_duplicate_finder.xml`: Change hardcoded `@android:color/white` to `?attr/colorOnPrimary` on `btnResetDupFilter` (`L451-467`) and `btnSelectAllDuplicates` (`L583-604`, text + `iconTint`).
  - `FolderDuplicateFinderActivity.kt` (`L319, L327`): Use resolved `?attr/colorOnPrimary` (instead of hardcoded `@color/white`) for active `btnScopeThisFolder` / `btnScopeAcrossStorage` text color on mobile.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerActivity.kt` (Mobile & TV)
- **What:** Ensure `fabDeleteDuplicates` has guaranteed contrast ink across all themes/Colorblind palettes, and fix TV focus/navigation/styling gaps.
- **Key details:**
  - Mobile `fabDeleteDuplicates`: Ensure text and icon tint use contrast-checked ink for `?attr/ufmDenied` (white in Light/Dark, dark ink only if Colorblind palette maps `ufmDenied` to a high-luminance color).
  - TV `setupTvFocus()` (`L256-282`): Replace manual `OnFocusChangeListener` tab text coloring with 3-state `tabLayout.tabTextColors` (`@color/tv_button_text_selector`).
  - TV `dispatchKeyEvent()` (`L480-496`): When `KEYCODE_DPAD_DOWN` is pressed from `tabLayout` on `TAB_DUPLICATES`, route focus to the first visible focusable view inside `layoutDuplicateFilters` (or `layoutDuplicateControls`) before `recyclerAnalyzerList`.
  - TV Drive Spinner (`L600-603`): Inflate `R.layout.item_drive_spinner_tv` when `isTv == true`.
  - TV `OverviewTabFragment.bindReport()` (`L1695-1697`): Preserve `selector_tv_storage_category_icon_tint` on TV category icons instead of overwriting with a static single-color `ColorStateList` (build a 2-state `ColorStateList` with `state_focused` -> `ufmFocusFillText` and default -> `focusAccent`).

### 2. Android TV Layout & Adapter Compliance Fixes
#### `app/src/main/res/layout/activity_storage_analyzer_tv.xml`
- **What:** Fix TabLayout text colors and Delete FAB styling.
- **Key details:**
  - `tabLayout` (`L116-135`): Set `app:tabTextColor="@color/tv_button_text_selector"` and `app:tabSelectedTextColor="@color/tv_text_primary"` (or drive via `tabTextColors` state list in code).
  - `fabDeleteDuplicates` (`L150-165`): Use danger/frosted TV styling (e.g., `@drawable/selector_tv_button_danger` or danger-aware `ColorStateList`) with `@color/selector_tv_danger_button_text` instead of unfocused green `?attr/ufmRiskSafe`, and set `android:focusableInTouchMode="false"`.

#### `app/src/main/res/layout/fragment_analyzer_overview_tv.xml`
- **What:** Fix `layoutUsageSummary` (`L142-167`) non-compliant focus highlight.
- **Key details:** Apply `@drawable/selector_tv_storage_category_bg` and `@color/selector_tv_storage_category_text_primary` / `_secondary` with `duplicateParentState="true"` (or remove `focusable="true"` if it has no click action).

#### `app/src/main/res/drawable/bg_tv_reindex_option_card.xml`
- **What:** Add 3-state `state_selected="true"` / `state_checked="true"` item.
- **Key details:** Insert selected/checked state (`?attr/ufmFocusAccentSurface` fill + 2dp `?attr/ufmFocusAccent` stroke) between `state_focused` and default, matching `selector_tv_button.xml`.

#### `app/src/main/res/layout/dialog_duplicate_strategy_tv.xml` & `app/src/main/res/layout/dialog_duplicate_completion_tv.xml`
- **What:** Fix focus text/icon inversion and hero icon visibility on TV.
- **Key details:**
  - `dialog_duplicate_strategy_tv.xml`: Add `android:duplicateParentState="true"` to the inner `FrameLayout` (`L64,130,196`) and `LinearLayout` (`L80,146,212`) wrappers inside the 3 strategy cards; style `checkRememberStrategy` (`L247-258`) with `selector_tv_button` / `tv_button_text_selector`; change hero icon (`L27`) `app:tint` from `@color/tv_button_focused_yellow_text` to `@color/tv_icon_tint`.
  - `dialog_duplicate_completion_tv.xml` (`L27`): Change hero icon `app:tint` from `@color/tv_button_focused_yellow_text` to `@color/tv_icon_tint`.

#### `app/src/main/res/layout/sheet_duplicate_safety_tv.xml`
- **What:** Fix `btnCancel` unfocused readability (`L70-79`).
- **Key details:** Change `android:textColor="@color/selector_tv_btn_secondary_text"` to `android:textColor="@color/tv_button_text_selector"` and add `android:focusable="true"`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/AnalyzerDuplicateAdapter.kt`, `AnalyzerJunkOldAdapter.kt`, `AnalyzerRecommendationAdapter.kt`
- **What:** Fix TV badge focus inversion and TV section header text token.
- **Key details:**
  - `AnalyzerDuplicateAdapter.kt` (`L253-271`): When `isTv == true`, apply a 2-state `ColorStateList` (`state_focused` -> `?attr/ufmFocusFillText`, default -> badge color) to `txtDupPreservedBadge` and `txtDupLocationBadge` so text inverts to dark on yellow focus.
  - `AnalyzerJunkOldAdapter.kt` (`L55`): When `isTv == true`, set section header text color to `@color/tv_text_secondary`.
  - `AnalyzerRecommendationAdapter.kt` (`L67`): When `isTv == true`, apply a 2-state `ColorStateList` (`state_focused` -> `?attr/ufmFocusFillText`, default -> `riskColor`) to `holder.txtRisk`.

### 3. `.nomedia` Unconditional Duplicate Exclusion
#### `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/FileIndexDao.kt`
- **What:** Exclude `.nomedia` (case-insensitive) from all duplicate detection and image-candidate Room queries.
- **Key details:** Add `AND LOWER(filename) != '.nomedia'` to:
  - `getDuplicates` (`L189-194`, Search "Find Duplicates" — per Clarification Q3)
  - `getDuplicateGroups` (`L456-467`)
  - `getFilesForHash` (`L469-476`)
  - `getFilesForHashes` (`L482-489`)
  - `getDuplicateGroupsForFolder` (`L495-519`, both outer `WHERE` and inner `SELECT DISTINCT hash` subquery)
  - `getFilesForHashesInFolder` (`L527-535`)
  - `getSizeNameDuplicateCandidates` (`L541-556`, both inner subquery and outer `WHERE`)
  - `getImageFilesForStorage` (`L561-569`)
  - `getImageFilesInFolder` (`L574-583`)

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerEngine.kt`
- **What:** Add defense-in-depth `.nomedia` exclusion in all duplicate detection pipelines and expose pure-Kotlin helpers for unit testing.
- **Key details:**
  - Add companion methods (pure Kotlin, no `android.util.Log`):
    - `fun isNomediaFileName(filename: String): Boolean = filename.equals(".nomedia", ignoreCase = true)`
    - `fun isExcludedDuplicateFile(file: FileIndex): Boolean` (checks `isNomediaFileName(file.filename)` and basename of `file.path` if `file.filename` is blank).
    - Pure `internal fun buildSizeAndNameGroupsPure(...)` (or filter step) callable from JVM tests.
  - Filter `!isExcludedDuplicateFile(it)` before grouping/hashing in:
    - `buildSizeAndNameGroups` (`L338-370`)
    - `buildPerceptualImageGroups` (`L372-459`) — before `computeDHash` loop
    - `buildDuplicateGroups` (`L461-532`) — before `candidates.size >= 2` and `computeFullHash`
    - `buildDuplicateGroupsForFolder` (`L534-639`) — before `candidates.size >= 2` and `computeFullHash`

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/PerceptualImageHasher.kt`
- **What:** Guard `isSupportedImage(filename, mimeType)` (`L28-36`).
- **Key details:** Return `false` immediately if `filename.equals(".nomedia", ignoreCase = true)` so `.nomedia` files with erroneous `image/*` MIME types are never treated as similar-image candidates.

#### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/DuplicateEnhancementsTest.kt`
- **What:** Add plain JVM JUnit 4 unit tests for `.nomedia` exclusion.
- **Key details:** Test:
  - Case variations (`.nomedia`, `.NOMEDIA`, `.NoMedia`) are excluded.
  - Both 0-byte and non-empty (e.g., 84-byte) `.nomedia` files are excluded.
  - Other hidden dot-files (`.info`, `.gitignore`) are NOT excluded and still form duplicate groups when identical.
  - `PerceptualImageHasher.isSupportedImage(".nomedia", "image/jpeg")` returns `false`.
  - When all candidate duplicates are `.nomedia`, result is an empty list (no empty groups, 0 reclaimable bytes).

#### `CHANGELOG.md`
- **What:** Record the bug fixes under the current top version header (`### Fixed`) at the end of `/implement` (no version bump).

---

## Data Model
No Room database schema changes or migrations required. `file_index` continues to index `.nomedia` files normally so file browsing, search, and Empty Folder Cleaner are unaffected; only duplicate detection queries and engine pipelines exclude `.nomedia`.

---

## Dependencies
No new third-party dependencies. No ProGuard / R8 rule changes required. No new string resources required (so no translation updates needed).

---

## Test Plan
1. **Automated Unit Tests:**
   - Run `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.DuplicateEnhancementsTest"` (and `DuplicateRetentionTest`) to verify `.nomedia` exclusion across case variations, 0-byte vs. non-empty files, non-`.nomedia` dot-files, perceptual image guard, and all-`.nomedia` empty result.
2. **Build Verification (All Flavours):**
   - Compile Mobile Google debug, Mobile FOSS debug, and TV Google debug variants (`./gradlew assembleMobileGoogleDebug assembleMobileFossDebug assembleTvGoogleDebug`) to verify XML resources, themes (`values`, `values-night`, `values-night-v31`), and Kotlin changes across flavours.
3. **Manual Verification — Mobile (Light Theme + Custom Wallpaper, Dark Theme, AMOLED, Colorblind):**
   - Open Storage Analyzer → Duplicates with a light Custom Canvas wallpaper enabled: verify selected **Detection** chip, selected **Min size** chip, **Select All Duplicates**, and **Delete All Duplicates** FAB all show crisp white text (matching Issue #106 screenshot).
   - Switch to Dark theme and AMOLED theme: verify all chips, **Select All Duplicates**, **Delete All Duplicates**, and Safety Sheet **Delete Anyway** have high-contrast readable text.
   - Check Overview, Large Files, Incomplete, Junk & Cache, and Suggestions tabs for any contrast regressions.
   - Place multiple identical `.nomedia` files (0-byte and 84-byte, plus `.NOMEDIA`) in different folders, re-index, and scan with `Size + Name`, `Content Hash`, and `Similar Images` with `Min size = All`: verify zero `.nomedia` entries appear, summary counts exclude them, and other duplicate dot-files (e.g., `.info`) still appear.
   - Remove all other duplicates leaving only `.nomedia` copies: verify empty / no-duplicates state renders cleanly.
4. **Manual Verification — Android TV (D-Pad & Colorblind Palette):**
   - Navigate Storage Analyzer tabs, filter chips (`Detection`, `Min size`), `Select All Duplicates`, `Clear Selection`, `Delete All Duplicates` FAB, Drive Spinner dropdown, Duplicate Strategy dialog, and Safety Sheet using D-pad: verify Focused (yellow + dark text/icons), Selected/Checked unfocused (accent fill + 2dp border + white text), and Unfocused (frosted glass + bright white text/icons) states, including with a Colorblind Palette enabled.

---

## Risks & Mitigations
- **Risk:** Skipping `Button` subclasses in `ThemeHelper.applyAdaptiveActivityInk()` could leave an unstyled transparent text-only `Button` un-tinted on custom wallpapers elsewhere in the app.
  - **Mitigation:** Most borderless text buttons in UFM use `MaterialButton` (`Widget.Material3Expressive.Button.TextButton`) inside `MaterialCardView`s or dialogs (already skipped by `MaterialCardView` or tinted by theme tokens), while bare labels use `TextView`. Skipping `MaterialButton` / `Chip` / non-`CompoundButton` `Button` specifically prevents clobbering filled buttons, FABs, and chips while preserving `TextView` and `CheckBox`/`Switch` adaptive ink on transparent wallpapers.
- **Risk:** `values-night-v31/themes.xml` change affects `colorOnPrimary` globally on Android 12+ Dark theme.
  - **Mitigation:** This restores parity with `values-night/themes.xml:4-5` (which already sets `@color/ufm_on_primary`), fixing an accidental omission rather than introducing a new color value.
- **Risk:** SQLite `LOWER(filename) != '.nomedia'` on `file_index` table.
  - **Mitigation:** `LOWER()` is standard SQLite, already used in `FileIndexDao.kt` (e.g., `LOWER(extension)` at `L565`), and evaluated on the already-filtered `storageId` / `isDirectory = 0` subset with negligible overhead.
