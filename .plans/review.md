# Code Review: Empty Folder Cleaner (Issue #69)

## Summary
The Empty Folder Cleaner implementation across `EmptyFolderCleanerEngine`, `EmptyFolderCleanerViewModel`, `EmptyFolderCleanerAdapter`, `EmptyFolderCleanerActivity`, `EmptyFolderCleanerPreferenceManager`, Storage Analyzer, and the File Browser entry points is clean, well-structured, and adheres closely to UFM's Kotlin, Coroutine, `UFMStandard`, TV/Mobile dual-layout, and registration conventions. Safety invariants (live post-order DFS, `listFiles() == null` fail-safe, symlink/loop guard, `Android/` & UFM internal exclusions, and bottom-up TOCTOU re-verified non-recursive deletion) are solid and verified by 10 passing plain-JUnit tests. No **Critical** or **Major** defects were found; 3 **Minor** edge-case improvements and 1 **Suggestion** are noted below.

## Findings

### 🔴 Critical
- None.

### 🟠 Major
- None.

### 🟡 Minor
- **[EmptyFolderCleanerActivity.kt:271-293]** *Drive spinner selection can desync on configuration change (rotation).* In Drive Mode, if the user switches from Drive 0 to Drive 1 and rotates the screen, `setupDrivePicker()` re-selects `initialTargetPath` (Drive 0) while the surviving `ViewModel` still holds Drive 1's scan results. — *Suggested fix: Expose `currentRootPath` from `EmptyFolderCleanerViewModel` and compute `initialIdx` from `viewModel.currentRootPath.ifEmpty { initialTargetPath }`.*
- **[EmptyFolderCleanerActivity.kt:222]** *SAF-backed removable volume check requires `dir.exists()` first.* On Android 11+ mounts where POSIX `File.exists()` returns `false` even though a SAF tree grant exists, `dir.exists() && (dir.canRead() || SafTreeManager.hasTreePermissionForPath(...))` could hide an accessible SAF volume. — *Suggested fix: Change condition to `(dir.exists() && dir.canRead()) || SafTreeManager.hasTreePermissionForPath(this, dir.absolutePath)`.*
- **[EmptyFolderCleanerActivity.kt:301-306]** *Folder Mode `selectedVolumeRootPath` fallback for `saf://` paths.* When Folder Mode is launched on a custom SAF location (`saf://<id>/sub/folder`), `IndexingRepository.resolveStorageForPath(normTarget)` returns an empty `volumeRoot` and falls back to `"/storage/emulated/0"`, which breaks `EXTRA_MOUNT_PATH` if the user taps Inspect Folder. — *Suggested fix: When `normTarget.startsWith("saf://")`, derive `selectedVolumeRootPath` as `"saf://" + normTarget.removePrefix("saf://").substringBefore("/")`.*

### 🔵 Suggestions
- **[EmptyFolderCleanerViewModel.kt:43-44]** *Use `SharedFlow` for one-shot deletion toast event.* `_lastDeleteResult` is currently a `MutableStateFlow<DeleteResult?>(null)` with manual `consumeDeleteResult()`. Switching to `MutableSharedFlow<DeleteResult>(extraBufferCapacity = 1)` removes the manual consume boilerplate and aligns with one-shot event best practices.

## Checklist Coverage
- **Kotlin Correctness:** Clean (zero `!!`, sealed `UiState`, immutable `data class` models, no blocking calls on Main thread).
- **Coroutines & Flow:** Clean (`viewModelScope`, `Dispatchers.IO`, `repeatOnLifecycle(Lifecycle.State.STARTED)`, cancellable jobs, `ensureActive()`).
- **XML Views, Layouts & UFMStandard:** Clean (56dp Mobile / 72dp TV headers, `bg_dialog_glass` + `R.style.UFM_Dialog` + transparent window + embedded buttons, custom `item_dropdown_popup` / `item_tv_spinner_dropdown` spinners, TV D-pad focus selectors, `contentDescription` on interactive icons).
- **Android Lifecycle & Architecture:** Clean (no Context/View leaks in ViewModel, zero concrete Activity casts in `FileBrowserFragment`).
- **Performance:** Clean (`RecyclerView` + `ListAdapter` + `DiffUtil`, throttled scan progress updates).
- **UFM Conventions, Flavours & R8:** Clean (`attachBaseContext`, `enableEdgeToEdge()`, Mobile+TV layouts, full Icon/Toolbar/SettingsBackup registrations, flavour `app/src/foss/res/` sweep verified, zero new dependencies / R8 impact, `translate_strings.py verify` passed).
- **Tests:** Clean (10 plain-JUnit tests in `EmptyFolderCleanerEngineTest.kt`, zero `android.util.Log` in pure engine).

## Verdict
**Approve** — All 3 minor findings and 1 suggestion have been applied and verified (`EmptyFolderCleanerActivity.kt`, `EmptyFolderCleanerViewModel.kt`). Ready for `/securitycheck`.
