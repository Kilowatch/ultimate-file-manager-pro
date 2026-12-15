# Code Review: Duplicate Finder & Storage Analyzer Enhancements (Issue #81)

## Summary
The implementation covers all four Issue #81 requirements across both `StorageAnalyzerActivity` (and `DuplicatesTabFragment`) and `FolderDuplicateFinderActivity`, including `PerceptualImageHasher`, `DuplicateCleanerUiHelper`, `AnalyzerDuplicateAdapter`, and Mobile/TV XML layouts. While the overall architecture and string/flavour hygiene are solid, the review identified **1 Critical** compile error (`Toast` import in `StorageAnalyzerActivity.kt`), **15 Major** issues across coroutine lifecycle/cancellation, state synchronization after deletion, TV focus/contrast, `ScrollView` height capping, and main-thread I/O, plus **Minor** and **Suggestion** items.

---

## Findings

### 🔴 Critical
- **[StorageAnalyzerActivity.kt:178, 735, 743, 1811]** Unresolved `Toast` reference (compile error) — `Toast.makeText(...)` is called without `import android.widget.Toast`. — *Suggested fix: Add `import android.widget.Toast`.*

### 🟠 Major
1. **[StorageAnalyzerActivity.kt:486–506, 552–587, 635–637 in StorageAnalyzerEngine.kt]** Unverified/unreadable files marked `isVerified = true` in `CONTENT_HASH` mode — When `computeFullHash` throws or `SafTreeManager.openInputStream` returns `null` (returning `""`), unreadable files group together as `isVerified = true` duplicates. — *Suggested fix: Return `null` from `computeFullHash` when unreadable and skip or mark `isVerified = false`.*
2. **[StorageAnalyzerViewModel.kt:71–74, 132–153, 170–229]** Coroutine race conditions & broken cancellation — Initial `analyze()` runs `runDuplicateStage()` inside `analyzeJob` rather than `duplicateScanJob`, so `cancelDuplicateScan()` does not stop it; `rescanDuplicatesOnly()` and `reindexAndAnalyze()` do not cancel `analyzeJob` first. — *Suggested fix: Cancel active `analyzeJob`/`duplicateScanJob` consistently and run duplicate stage in `duplicateScanJob`.*
3. **[FolderDuplicateFinderViewModel.kt:65–72]** `CancellationException` swallowed in `scanFolder()` pre-scan reindex — `catch (e: Exception)` catches `CancellationException` and continues scanning. — *Suggested fix: Rethrow `CancellationException`.*
4. **[FileIndexDao.kt:541–548 & StorageAnalyzerEngine.kt:95–125, 381–420]** Unbounded full-storage DB load into memory + `O(N²)` perceptual clustering — `getAllNonDirFilesForStorage` loads every non-directory row even for `THIS_FOLDER_ONLY` or `PERCEPTUAL_SIMILARITY`. — *Suggested fix: Add DAO queries for `SIZE_AND_NAME` and image-filtered `PERCEPTUAL_SIMILARITY` (with optional folder prefix).*
5. **[StorageAnalyzerEngine.kt:430–440]** Perceptual `similarityPercent` uses `minDist` of connected component — Transitive BFS chains can report `100%` similarity for the entire group even when endpoints differ. — *Suggested fix: Compute similarity relative to the group's anchor or use average/max distance within the component.*
6. **[StorageAnalyzerEngine.kt:356]** Duplicate group hash collision in `SIZE_AND_NAME` mode — `String.hashCode()` can collide for different filenames of identical size. — *Suggested fix: Use a collision-free key such as `"sn_${key.first}_${key.second}"`.*
7. **[AnalyzerDuplicateAdapter.kt:81–85, 103, 112, 121, 231]** Main-thread synchronous file I/O in `onBindViewHolder` and `selectAllDuplicates` — `SparseFileUtils.getFileAllocation(File(path))` runs synchronously on the UI thread. — *Suggested fix: Pre-compute or cache allocation stats on `Dispatchers.IO`.*
8. **[AnalyzerDuplicateAdapter.kt:148–155]** `removeFiles()` leaves stale `wastedBytes` and fails to call `onSelectionChanged` — Group headers show stale savings and the host FAB count is not updated. — *Suggested fix: Recalculate `wastedBytes` and invoke `onSelectionChanged(checkedFiles.size)`.*
9. **[item_analyzer_duplicate_file_tv.xml:158–170]** White icon tint (`@color/tv_text_primary`) on yellow TV focus background (`selector_tv_icon_btn`) for `btnDupFileInfo` — Poor contrast when focused on TV. — *Suggested fix: Use `@color/selector_tv_icon_tint_yellow`.*
10. **[dialog_duplicate_file_actions.xml:103–107 & dialog_duplicate_file_actions_tv.xml:81–85]** `android:maxHeight` on `ScrollView` is silently ignored — Long paths expand unboundedly and can push action buttons off-screen. — *Suggested fix: Cap height via `ConstraintLayout` (`layout_constraintHeight_max`) or programmatic max-height.*
11. **[DuplicateCleanerUiHelper.kt:384, 403]** Main-thread `f.exists()` and `resolvedFile.length()` in `openDuplicateFile()`. — *Suggested fix: Check existence on `Dispatchers.IO`.*
12. **[DuplicateCleanerUiHelper.kt:195–200, 269–280]** `Long.MAX_VALUE.toDouble()` saturation edge case and `Infinity` classified as `invalid` instead of `overflow` in custom size validation. — *Suggested fix: Reject `>= Long.MAX_VALUE.toDouble()` and report overflow for `isInfinite()`.*
13. **[StorageAnalyzerActivity.kt:722–763, 1778–1807 & FolderDuplicateFinderActivity.kt:233–285]** Missing `repeatOnLifecycle(Lifecycle.State.STARTED)` on Flow collectors, plus unobserved `FolderDuplicateFinderViewModel.error` and replaying/misattributed `StorageAnalyzerViewModel.error`. — *Suggested fix: Wrap collectors in `repeatOnLifecycle(Lifecycle.State.STARTED)`, observe `error` in `FolderDuplicateFinderActivity`, and clear/distinguish `error` events.*
14. **[StorageAnalyzerActivity.kt:1052–1057, 1960–1976 & FolderDuplicateFinderActivity.kt:691–705]** Stale `DuplicatesTabFragment.filteredGroups`, `viewModel.report`, and `wastedBytes` after deletion. — *Suggested fix: Prune deleted files from `report.duplicateGroups` / `filteredGroups` with recalculated `wastedBytes`.*
15. **[StorageAnalyzerActivity.kt:496–507, activity_storage_analyzer.xml:34–44, 83–93, fragment_analyzer_list.xml:342–543]** TV `DPAD_DOWN` from `btnReindex`/`spinnerDrive` skips `tabLayout`, mobile `btnBack`/`btnReindex` have 20dp touch targets without ripple, and `fragment_analyzer_list.xml` action buttons lack TV focus selectors when `isTv == true`. — *Suggested fix: Route `DPAD_DOWN` to selected tab, expand mobile icon touch targets to 40dp with `selectableItemBackgroundBorderless`, and apply TV selectors in `DuplicatesTabFragment` when `isTv`.*

### 🟡 Minor
- **[FolderDuplicateFinderViewModel.kt:83–87 & StorageAnalyzerViewModel.kt:126–196]** Cancelled job `finally` blocks can reset `_isLoading` / `_isScanRunning` / `_isDuplicateScanRunning` while a replacement job is active.
- **[PerceptualImageHasher.kt:70–92, 126–135]** `openStream` omits `SafTreeManager.hasTreePermissionForPath`; `computeDHash` catches `Throwable` and may leak `decoded` if scaling throws.
- **[DuplicateCleanerUiHelper.kt:210–287, 307–366, 462, 496]** Missing `isFinishing || isDestroyed` guard before `dialog.show()`, `MediaScannerConnection.scanFile` passed `Activity` instead of `applicationContext`, `imgItemIcon` not bound to file type, `imeOptions="actionDone"` has no listener, non-null `findViewById` in `showCustomSizeDialog`, `btnCopyPath` touch target < 48dp on mobile.
- **[AnalyzerDuplicateAdapter.kt:76, 184–186, 217–295 & item_analyzer_duplicate_file.xml:22–27]** Hardcoded `"MD5 · ⋯..."` and `88` fallback, hardcoded hex colors, per-bind `setOf(...)` allocations, `O(N)` group lookup, `FileIndex` equality vs `path` matching, missing `contentDescription`/`labelFor` on mobile checkbox.
- **[StorageAnalyzerActivity.kt:179 & FolderDuplicateFinderActivity.kt:550–610, 735–739]** Optimistic `selectedDrive = drive.copy(isIndexed = true)`, TV delete/completion dialogs missing `650dp` width + initial focus, deprecated `onBackPressed()`, missing `scrollbars="vertical"` on `RecyclerView`s, `layoutEmptyState` bottom constraint in `fragment_analyzer_list.xml`.
- **[DuplicateEnhancementsTest.kt]** Missing tests for `StorageAnalyzerEngine` grouping, `DuplicateRetentionPolicy.fromKey`, ViewModel cancellation, and `PerceptualImageHasher` edge cases.

### 🔵 Suggestions
- Combine `btnResetDupFilter` to reset both `minSizeBytes` and `detectionMethod` in one tap; align `fabDeleteDuplicates` tint (`?attr/ufmDenied`); use `scaled.getPixels(...)` in `PerceptualImageHasher`.

---

## Checklist Coverage
- **Clean:** Plain-JUnit `android.util.Log` guard, `strings.xml` escaping/format specifiers, `foss`/`tv` flavour override sweep, `SettingsBackupManager` registration.
- **Findings:** Kotlin Correctness, Coroutines & Flow, Performance, UFMStandard XML/TV Focus, Lifecycle, Accessibility, Tests.

## Verdict
**Needs changes before merge** — fix the Critical `Toast` import and Major findings above, then run `/securitycheck` and `/verify`.
