# Code Review: Permanent Delete Inside `.UFM_Recyclebin`

## Summary
The implementation follows the approved plan cleanly and passes plain-JUnit compatibility, coroutine `CancellationException` rethrowing, flavour override checks, and string XML checks. However, two parallel read-only reviews identified **1 Critical** compile error (accidental duplicate edit in `showFolderOrContentsChoiceDialog`), **3 Major** bugs/duplication issues (unescaped SQLite `LIKE` wildcards, unscoped network `trashPath` DB deletion across shares, and duplicated local-delete loop lacking per-item `try/catch` in `FileBrowserActivity`), **3 Minor** items (missing-file shortcut passing `isDirectory = false`, missing detached/lifecycle guards in `TwinWindowActivity.refreshFragment`, repeated bypass-partition boilerplate in `FolderDeleteRulesManager`, plus additional edge-case unit tests), and **1 Suggestion** on placeholder preservation during translation.

## Findings

### 🔴 Critical
- **[DeleteFlowDialogHelper.kt:197-199]** Unresolved reference `classification` inside `showFolderOrContentsChoiceDialog` — caused by an accidental duplicate replacement from `showDeleteConfirmDialog`. Will fail compilation. — *Fix: Remove lines 197–199, or guard with `if (isTv && folderClassification.isAllPermanentDelete && contentsClassification.isAllPermanentDelete) { btnCancel.post { btnCancel.requestFocus() } }`.*

### 🟠 Major
- **[RecycleBinDao.kt:23-24, RecycleBinManager.kt:524]** Unescaped SQLite `LIKE` wildcards (`%`, `_`, `\`) in `deleteByTrashPathOrPrefix` — folder names inside `.UFM_Recyclebin` frequently contain `_` or `%`, causing `LIKE` to over-match unrelated DB rows. — *Fix: Add `ESCAPE '\'` to the SQL query and escape `\`, `%`, `_` via `FolderDeleteRuleResolver.escapeSqlLikePattern(value)` (pure Kotlin so it can be unit tested).*
- **[RecycleBinDao.kt:20-24, RecycleBinManager.kt:509-534, DeleteFlowDialogHelper.kt:387-389]** Unscoped `trashPath` deletion for relative network paths — network entries store relative `.UFM_Recyclebin/<name>` paths with no share ID prefix, so deleting on Share A can wipe an identically named DB row from Share B. — *Fix: Add optional `storageId: String? = null` to `removeEntriesForDeletedTrashPath` and add `storageId`-scoped DAO queries (`deleteByTrashPathForStorage`, `deleteByTrashPathOrPrefixForStorage`). Pass `share.id` from `deleteNetworkItemsWithRules` and resolved `storageId` from `deleteLocalItemsWithRules`.*
- **[FileBrowserActivity.kt:4478-4568 vs DeleteFlowDialogHelper.kt:261-330]** Duplicated local-delete pipeline and missing per-item `try/catch` in `FileBrowserActivity.performDelete` — an exception on one item aborts the remaining batch and skips `loadDirectory(currentDir)`. — *Fix: Delegate `FileBrowserActivity.performDelete` execution directly to `DeleteFlowDialogHelper.deleteLocalItemsWithRules(this@FileBrowserActivity, filesToDelete)`.*

### 🟡 Minor
- **[DeleteFlowDialogHelper.kt:293-319]** Missing-file shortcut inside `.UFM_Recyclebin` passes `isDirectory = false` — when an already-deleted item was originally a directory, `file.isDirectory` returns `false`, so nested descendant DB entries are not cleared. — *Fix: Pass `val treatAsDir = wasDir || alreadyMissingInsideTrash` to `removeEntriesForDeletedTrashPath` (safe once `LIKE` escaping and `storageId` scoping are in place).*
- **[FolderDeleteRulesManager.kt:141-228]** Repeated bypass-partition boilerplate across all 4 `classify*` methods. — *Fix: Extract a private `classifyWithBypass` helper.*
- **[TwinWindowActivity.kt:1491-1505, 2629-2640]** `refreshFragment` and `onRestored` lack `isAdded` / `!isFinishing && !isDestroyed` guards (stale cached `pane1`/`pane2` references can be detached). — *Fix: Guard `if (fragment == null || !fragment.isAdded) return` in `refreshFragment`, and check `!isFinishing && !isDestroyed` in `onRestored`.*
- **[FolderDeleteRuleResolverTest.kt:189-218]** Missing unit tests for backslash paths, repeated slashes, trailing slash on child directory inside trash, custom `trashFolderName`, and `escapeSqlLikePattern`. — *Fix: Add those test cases.*

### 🔵 Suggestions
- **[app/src/main/res/values/strings.xml:487-488]** Keep `%1$s` placeholder intact when syncing translations via `python -u translate_strings.py verify`.

## Checklist Coverage
- **Kotlin Correctness:** Findings above (Critical + Major).
- **Coroutines & Flow:** Clean (`CancellationException` rethrown everywhere; IO dispatched properly).
- **XML Views & UFMStandard:** Clean (reuses existing glass dialog & TV focus selectors).
- **Lifecycle & Architecture:** Minor finding in `TwinWindowActivity.refreshFragment`.
- **Flavour Overrides & Strings:** Clean (no overrides in `app/src/foss/res/` or `app/src/tv/res/`; valid XML formatting).
- **Plain-JUnit Compatibility:** Clean (no `android.*` imports in `FolderDeleteRuleResolver.kt`).
- **Tests:** Minor gaps noted above.

## Verdict
Needs fixes before running tests/merge — all findings approved for immediate fix by user.
