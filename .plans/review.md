# Code Review: Long-Press File Actions in Storage Analyzer (Issue #94)

## Summary
The implementation cleanly reuses `LargeFilesTabHost.showLargeFileActionDialog(file: FileIndex)` across **Junk & Old** and **Incomplete Downloads**, keeps section headers non-long-clickable, fixes 0-byte move validation, and upgrades TV dialog focus contrast in `dialog_analyzer_large_file_actions_tv.xml`. Overall quality is solid, with two Major issues (main-thread disk I/O for missing-file checks and `KEYCODE_MENU` child-focus traversal), two Minor issues (swallowed exception in `pruneMissingFile` and generic toast instead of a specific missing-file message), and two Suggestions (deduplicating the missing-file check and nulling empty adapter references in fragments).

## Findings

### 🔴 Critical
None.

### 🟠 Major
- **[StorageAnalyzerActivity.kt:1265,1345,1426]** `File(file.path).exists()` and `SafTreeManager.hasTreePermissionForPath(...)` are called on the main thread inside `openLargeFile`, `executeDeleteLargeFile`, and `executeMoveLargeFile` — disk I/O on `Dispatchers.Main` can cause frame drops or ANRs on slow/mounted storage. — *Suggested fix: Extract a `suspend fun isLocalFileMissing(file: FileIndex): Boolean` executed on `Dispatchers.IO` and call it inside `lifecycleScope.launch` in all three methods.*
- **[StorageAnalyzerActivity.kt:340-355]** In `dispatchKeyEvent`, `KEYCODE_MENU` only checks `focused.isLongClickable && focused.performLongClick()` on the exact focused view — if focus sits on a child view inside a `RecyclerView` row, the long-click listener attached to the row `itemView` will never fire. — *Suggested fix: Walk up the parent chain inside `recyclerAnalyzerList` to find the nearest `isLongClickable` view and call `performLongClick()` on it.*

### 🟡 Minor
- **[StorageAnalyzerActivity.kt:1248]** `pruneMissingFile` catches `Exception` and silently ignores it (`catch (e: Exception) { /* ignore */ }`) — violates the review guideline against silent catch blocks. — *Suggested fix: Log the failure via `GoRoLog.w(TAG, "Failed to prune missing file from index: ${e.message}")`.*
- **[StorageAnalyzerActivity.kt:1252]** `pruneMissingFile` shows the generic `R.string.error` toast rather than a specific file-not-found message. — *Suggested fix: Reuse an existing localized "file not found" string resource from `strings.xml` if one is already present.*

### 🔵 Suggestions
- **[StorageAnalyzerActivity.kt:1262,1341,1422]** The missing-file guard logic (`isSaf`, `isProtected`, `!exists()`) is duplicated three times — consolidating it into `isLocalFileMissing(file)` improves readability and prevents drift.
- **[StorageAnalyzerActivity.kt:2115,2168]** In `IncompleteTabFragment.removeFile` and `JunkOldTabFragment.removeFile`, set `incompleteAdapter = null` / `junkOldAdapter = null` when `nowEmpty` is `true` so fragment state stays consistent with `bindReport`.

## Checklist Coverage
- **Kotlin Correctness:** Findings (silent catch in `pruneMissingFile`). No unnecessary `!!`.
- **Coroutines & Flow:** Findings (main-thread `File.exists()` in three methods). Uses `lifecycleScope` properly; no `GlobalScope` or `runBlocking`.
- **XML Views, Layouts & UFMStandard:** Clean — `dialog_analyzer_large_file_actions_tv.xml` updated with `duplicateParentState="true"` and focus-aware selectors (`tv_button_text_selector` / `selector_tv_danger_button_text`).
- **Android Lifecycle & Architecture:** Clean — fragments use `LargeFilesTabHost` interface, no concrete Activity casts, no stale adapter refs in Activity.
- **TV-Specific:** Finding (`KEYCODE_MENU` parent walk to `isLongClickable` row).
- **Flavours & Strings:** Clean — no non-`main` overrides exist; no modified/added English strings.

## Verdict
Approve with fixes — all 2 Major, 2 Minor, and 2 Suggestion findings are pre-approved by the user and will be applied now before running T010.
