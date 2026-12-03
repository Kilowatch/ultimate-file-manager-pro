# Code Review: Per-Folder Deletion Rules

## Summary
The Per-Folder Deletion Rules implementation is well-structured, compiles cleanly across both Google and FOSS flavors, and passes all 8 unit tests in `FolderDeleteRuleResolverTest`. Core path normalization, closest-ancestor resolution, UFMStandard glass dialogs, Mobile/TV dual layouts, Toolbar/Icon Customization checklists, and Fragment self-containment (zero concrete Activity casts) are clean. However, the audit uncovered **2 Major** gaps (Shizuku/Root child listing for "Delete contents only", and missing `onFolderRenamedOrMoved` hooks on Cut & Paste folder moves) and **4 Minor / Suggestion** improvements worth addressing before `/securitycheck`.

## Findings

### 🔴 Critical
*None.*

### 🟠 Major
1. **[DeleteFlowDialogHelper.kt:192-206 & FileBrowserActivity.kt:4441-4456]** `listLocalFolderChildren` / `performDeleteFolderContents` only handles SAF and `File.listFiles()`, omitting **Shizuku** (`ShizukuShellWrapper`) and **Root** (`RootShellWrapper`) directories — On Shizuku-protected paths (e.g. `Android/data/...`) or Root paths, `folder.listFiles()` returns `null`, so "Delete contents only" falsely reports `"Selected folder(s) are already empty"`. Also `FileBrowserActivity.performDeleteFolderContents` duplicates `DeleteFlowDialogHelper.listLocalFolderChildren`.
   - *Suggested fix:* Add `ShizukuShellWrapper` and `RootShellWrapper` listing branches inside `DeleteFlowDialogHelper.listLocalFolderChildren` and have `FileBrowserActivity.performDeleteFolderContents` delegate to it.

2. **[FileBrowserActivity.kt / TwinWindowActivity.kt / TabbedBrowserActivity.kt / NetworkBrowserActivity.kt]** `FolderDeleteRulesManager.onFolderRenamedOrMoved` is hooked on folder **Rename**, but not yet invoked when a folder is **Moved** via Cut & Paste (`performPaste` / `performTransfer`) — A folder with a custom Delete Rule moved into another directory would lose its rule instead of migrating to the new path (FR-15).
   - *Suggested fix:* Hook `FolderDeleteRulesManager.onFolderRenamedOrMoved(...)` after successful directory Cut/Move paste operations in local and network transfer handlers.

### 🟡 Minor
3. **[DeleteFlowDialogHelper.kt:229, 281, 326, 351]** Broad `catch (_: Exception)` inside `suspend fun` loops swallows `CancellationException` — If the host Activity/Fragment is destroyed mid-delete, coroutine cancellation is converted into `failCount++` instead of propagating cleanly.
   - *Suggested fix:* Add `if (e is kotlinx.coroutines.CancellationException) throw e` before handling errors in each `catch` block.

4. **[FolderDeleteRulesManager.kt:239-277]** `getAllRules(context)` re-parses JSON from `SharedPreferences` on every call — In tight loops (`FolderDuplicateFinderActivity.kt:526`, `StorageAnalyzerActivity.kt:970`), deleting hundreds of files repeatedly parses the JSON string.
   - *Suggested fix:* Cache the parsed `List<FolderDeleteRule>` in memory inside `FolderDeleteRulesManager` (keyed/invalidated on `writeRulesLocked` and invalidated if the raw SharedPreferences string changes, e.g., after Settings Restore).

5. **[SlideShowActivity.kt:1141-1180]** On SAF files with a `RECYCLE_BIN` rule (or global Recycle Bin ON), the confirmation dialog shows `"Move to Recycle Bin"`, while line 1173 (`val shouldRecycle = !isSaf && recycleEnabled`) silently falls back to `SafTreeManager.delete` (permanent delete) — Even though `RecycleBinManager.moveToTrash` already supports SAF files.
   - *Suggested fix:* Allow `RecycleBinManager.moveToTrash` for SAF files in `SlideShowActivity.performDeleteLocal` (matching `FileBrowserActivity`), or reflect `!isSaf` in the dialog so the confirmation never contradicts the actual action.

### 🔵 Suggestions
6. **[FolderDeleteRulesAdapter.kt:19-23]** Uses `notifyDataSetChanged()` instead of `ListAdapter` + `DiffUtil` — Fine for small rule lists, but `DiffUtil` gives smoother item removal animations in `FolderDeleteRulesActivity`.

## Checklist Coverage
- **Kotlin Correctness:** Clean (zero `!!`, clean value types, pure resolver isolated). Minor finding on `CancellationException` handling (#3).
- **Coroutines & Flow:** Clean (`lifecycleScope` / `viewModelScope`, `Dispatchers.IO` for disk/network, zero `GlobalScope` / `runBlocking`). Minor finding #3.
- **XML Views, Layouts & UFMStandard:** Clean (`bg_dialog_glass`, `R.style.UFM_Dialog`, transparent window, embedded buttons, glass option cards, 56dp mobile / 72dp TV headers, vertical `fadeScrollbars="true"`, `contentDescription` on interactive icons).
- **Android Lifecycle & Architecture:** Clean (zero concrete Activity casts in `FileBrowserFragment` or `NetworkBrowserFragment`, no Context/View stored in ViewModels).
- **Performance:** Minor finding #4 (in-memory rule cache for tight batch loops).
- **UFM Conventions, Flavours & R8:** Clean (`attachBaseContext`, `enableEdgeToEdge()`, Mobile + TV layouts, all 4 browsers synchronized, all 7 Icon Customization locations registered, `recycle_bin_prefs` backed up, FOSS flavour swept, no R8 wildcards). Major findings #1 and #2 for full Shizuku/Root and Move parity.
- **Tests:** Clean (`FolderDeleteRuleResolverTest` pure JUnit, zero `android.util.Log` in resolver, 8/8 passing).

## Verdict
**Approved — All 6 findings (#1–#6) resolved:**
- #1: Added Shizuku (`ShizukuShellWrapper.listFiles`) & Root (`RootShellWrapper.listFiles`) support to `DeleteFlowDialogHelper.listLocalFolderChildren` and deduplicated `FileBrowserActivity.performDeleteFolderContents`.
- #2: Hooked `FolderDeleteRulesManager.onFolderRenamedOrMoved` (and cross-share `onFolderDeleted`) in `LocalPasteEngine.kt`, `NetworkPasteEngine.kt`, and `BatchRenameExecutor.kt`.
- #3: Rethrew `CancellationException` in all `catch` blocks inside `DeleteFlowDialogHelper.kt`.
- #4: Added synchronized in-memory JSON cache in `FolderDeleteRulesManager.kt` keyed on raw prefs string.
- #5: Enabled SAF `RecycleBinManager.moveToTrash` in `SlideShowActivity.performDeleteLocal` so dialog and execution match.
- #6: Upgraded `FolderDeleteRulesAdapter.kt` to `ListAdapter` with `DiffUtil.ItemCallback`.

Ready to proceed to `/securitycheck`.
