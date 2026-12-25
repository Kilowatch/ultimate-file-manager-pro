# Code Review: Storage Analyzer Contrast Corrections & `.nomedia` Duplicate Exclusion (Issue #106)

## Summary
The implementation cleanly addresses Issue #106 across Mobile, Android TV, and Room/Engine duplicate detection, with zero Critical defects and zero flavour resource shadowing across `app/src/{amazon,foss,google,mobile,nonfoss,tv}/res/`. Two parallel review passes identified **3 Major**, **5 Minor**, and **2 Suggestion** findings — all of which are pre-approved and applied before Polish & Testing.

## Findings

### 🔴 Critical
*(None)*

### 🟠 Major
- **[StorageAnalyzerEngine.kt:334-367, 815-848]** Duplicated Size+Name grouping logic between `buildSizeAndNameGroups` and `buildSizeAndNameGroupsPure` — tests exercised a copy instead of the production path. — *Suggested fix: Consolidate into `buildSizeAndNameGroupsPure(..., onStep: () -> Unit = {})` and have `buildSizeAndNameGroups` delegate to it with `{ ctx.ensureActive() }`.*
- **[DuplicateSafetySheet.kt:79, sheet_duplicate_safety.xml:59, activity_storage_analyzer_tv.xml:165-168, DuplicateCleanerUiHelper.kt:197-202]** White text on `?attr/ufmStatusError` / `?attr/ufmDenied` becomes illegible (~1.3:1 contrast) in Dark + Colorblind mode where those tokens resolve to light pastels (`#EDD7E3`, `#F2D7D8`, `#DDDDDD`). — *Suggested fix: Apply `DuplicateCleanerUiHelper.contrastInkForBackground(...)` to `btnDeleteAnyway` (mobile) and build a 2-state TV danger `ColorStateList` (`state_focused` -> `contrastInkForBackground(ufmDenied)`, default -> `tv_text_primary`) in `DuplicateCleanerUiHelper.tvDangerTextColorStateList(ctx)` for TV danger buttons.*
- **[FolderDuplicateFinderActivity.kt:310-313, activity_folder_duplicate_finder_tv.xml:75-98]** TV scope buttons (`btnScopeThisFolderTv` / `btnScopeAcrossStorageTv`) retain Material3 default `backgroundTint`, masking `selector_tv_button` states. — *Suggested fix: Clear `backgroundTintList = null` in `updateScopeUI()` and add `app:backgroundTint="@null"` in XML.*

### 🟡 Minor
- **[StorageAnalyzerEngine.kt:799-802]** `isExcludedDuplicateFile` blank-filename fallback misses trailing slashes and backslash separators (`\\server\\share\\.nomedia`). — *Suggested fix: Normalize with `file.path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')`.*
- **[PerceptualImageHasher.kt:29-35]** `isSupportedImage(file: FileIndex)` does not apply the blank-filename path fallback, and line 34 introduces a circular dependency (`PerceptualImageHasher` -> `StorageAnalyzerEngine`). — *Suggested fix: Inline a shared/standalone `.nomedia` filename + basename check in `PerceptualImageHasher` (no reference to `StorageAnalyzerEngine`).*
- **[AnalyzerDuplicateAdapter.kt:237-289, AnalyzerRecommendationAdapter.kt:69-77]** Per-`onBindViewHolder` `ColorStateList` and theme-attribute allocations on TV, plus redundant `isDuplicateParentStateEnabled = true` already set in XML. — *Suggested fix: Lazily cache constant `ColorStateList` instances per adapter.*
- **[AnalyzerJunkOldAdapter.kt:70-74]** Sets TV header `textColor` on every bind instead of once in `onCreateViewHolder`. — *Suggested fix: Move TV header tint to `onCreateViewHolder`.*
- **[item_drive_spinner_tv.xml:3]** XML comment claims yellow focus fill activates inside Spinner `DropDownListView`, where Android uses `state_selected` rather than `state_focused`. — *Suggested fix: Update XML comment to accurately describe `state_selected` behavior.*

### 🔵 Suggestions
- **[DuplicateEnhancementsTest.kt:134-176]** Expand unit tests to cover folder-scoped `DuplicateScope.THIS_FOLDER_ONLY` / `ACROSS_STORAGE`, `PerceptualImageHasher.isSupportedImage(FileIndex)` with blank filename + `image/*` MIME, and trailing-slash / backslash paths.
- **[DuplicateCleanerUiHelper.kt:233-236, StorageAnalyzerActivity.kt:856-858, FolderDuplicateFinderActivity.kt:315-318]** Use `MaterialColors.getColor(ctx, attr, fallback)` instead of raw `TypedValue.data` for safer theme color resolution.

## Checklist Coverage
- **Kotlin Correctness & Coroutines:** Clean (after consolidating `buildSizeAndNameGroups`).
- **XML Views, Layouts & UFMStandard:** Clean (after Dark+Colorblind danger ink & TV scope `backgroundTintList` fixes).
- **Performance:** Clean (after caching adapter `ColorStateList`s).
- **Flavour Resource Sweep:** Verified clean across `amazon`, `foss`, `google`, `mobile`, `nonfoss`, `tv`.
- **Plain-JUnit & Security:** Verified clean (zero `android.util.Log` in pure helpers, no hardcoded credentials, safe SQLite `LOWER(filename) != '.nomedia'`).

## Verdict
Approve with fixes applied — all Major, Minor, and Suggestion items are being applied immediately prior to Polish & Testing.
