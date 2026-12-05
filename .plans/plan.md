# Implementation Plan: Network Read-Only Handling, Unified Twin Window Clipboard & NFS Navigation Fixes

## Goals
Satisfy all Success Criteria in `.plans/spec.md` and confirmed decisions in `.plans/clarifications.md`:
1. **Truthful Transfer & File-Op Outcomes (Issue 1):** Every file in Copy/Move/Delete/Rename/Create Folder has an explicit outcome (`SUCCEEDED`, `FAILED`, `SKIPPED`, `CANCELLED`); SMB/NFS post-write existence & size verification catches silent write failures; conflict dialogs never appear for known read-only destinations; partial/full failures immediately show a `UFMStandard` summary/error dialog (up to 15 failed items + reasons).
2. **Read-Only Connection & Destination Gating (Issue 2):** Respect `NetworkShare.readOnly` across all network share types plus passive local/SAF and NFS server-side writability checks (zero probe files); keep Paste FAB visible in read-only/disabled styling and open a dedicated Read-Only dialog (`OK` + `Edit Connection` shortcut for UFM read-only shares) instead of writable/conflict dialogs; gate other write actions consistently per pane.
3. **Single Shared Clipboard & Accurate Count (Issue 3):** Retire legacy `NetworkClipboard` wrapper; deduplicate `FileClipboard` items by connection + path; preserve UFM's multi-slot clipboard (up to 10 slots) across Standalone, Tabbed, and Twin Window so 1 copied item always displays `(1)`.
4. **Twin Window Clipboard Management (Issue 4):** Reuse the existing single-pane/TV clipboard sheet (`bottom_sheet_clipboard.xml` / `dialog_clipboard_tv.xml`) inside Twin Window, add Undo snackbar support on removal/clear, expose "Remove from clipboard" in Tools menu and "Clear clipboard" in menu, and keep both panes' Copy badges and Paste FABs synchronized in real time.
5. **NFS Navigation & WinNFSd First-Folder Fix (Issue 5):** Commit `currentPath` and breadcrumbs ONLY after `listFiles()` succeeds; guard against duplicate/in-flight taps; propagate NFS errors instead of returning `emptyList()`, retry stale handles once, fix `stripExportPrefix` collision, and guard `libnfs` paging against non-advancing cookies/empty `eof == 0` replies.
6. **Android TV Compliance:** All new/modified dialogs, buttons, clipboard controls, and menu items adhere to `UFMStandard` and the Android TV Focused / Selected / Unfocused readability standard (including Colorblind Palette).

---

## Architecture Overview

```
┌─────────────────────────────────────────────────────────────────────────┐
│  Standalone (FileBrowserActivity / NetworkBrowserActivity)              │
│  Tabbed     (TabbedBrowserActivity + File/NetworkBrowserFragment)       │
│  TwinWindow (TwinWindowActivity    + File/NetworkBrowserFragment x2)    │
└──────────────┬─────────────────────────┬──────────────────────┬─────────┘
               │                         │                      │
               ▼                         ▼                      ▼
┌──────────────────────────┐ ┌───────────────────────┐ ┌──────────────────────┐
│ TransferOutcomeTracker   │ │ DestinationWritability│ │ FileClipboard        │
│ TransferErrorClassifier  │ │   Checker (cached)    │ │ (single source of    │
│ TransferResultDialog     │ │ ReadOnlyDialogHelper  │ │  truth, deduped,     │
│   Helper (UFMStandard)   │ │                       │ │  snapshot/undo)      │
└──────────────────────────┘ │ Local/SAF: canWrite   │ │ ClipboardSheetHelper │
                             │ Share.readOnly: fast  │ │  (reuses existing    │
                             │ NFS: JNI statvfs+     │ │   mobile+TV layouts) │
                             │      nfs_access(W_OK) │ └──────────────────────┘
                             │ SMB/Other: UNKNOWN -> │
                             │   session cache on    │
                             │   ACCESS_DENIED       │
                             └───────────────────────┘
                                         │
                                         ▼
                             ┌───────────────────────┐
                             │ DirectoryNavigation   │
                             │   Guard (atomic path  │
                             │   commit + in-flight  │
                             │   dedup) + LibNfs     │
                             │   error propagation   │
                             └───────────────────────┘
```

### Key Architectural Decisions
1. **Pure-Kotlin Domain Helpers (Plain-JUnit Safe):** `TransferOutcomeTracker`, `TransferErrorClassifier`, `DestinationWritabilityCache`, and `DirectoryNavigationGuard` will contain zero `android.util.Log` calls so they run directly under plain JUnit 4 tests without Robolectric or `isReturnDefaultValues`.
2. **Retire `NetworkClipboard` Completely:** `NetworkClipboard` (`NetworkBrowserActivity.kt:90-145`) is merely a view over `FileClipboard.slots` remote items; keeping it caused `FileBrowserFragment.kt:3510` and `NetworkBrowserFragment.kt:2915` to sum `FileClipboard.totalItemCount() + NetworkClipboard.files.size` (double-counting every remote file). All 16 references will migrate directly to `FileClipboard`.
3. **Passive Writability Without Probe Files:**
   - Network share `share.readOnly == true` returns `WriteAccess.READ_ONLY_SETTING` immediately (0 RPCs).
   - NFS (`share.readOnly == false`) exposes a new JNI bridge `nfsCheckWritable(handle, path)` calling `nfs_statvfs64` (`ST_RDONLY`) + `nfs_access(W_OK)` from bundled `libnfs` (0 probe files).
   - SMB (`share.readOnly == false`) uses prebuilt `app/libs/rclone.aar` (`smb-wrapper/smbclient.go`), which does not expose SMB share access masks without rebuilding Go AAR; therefore it starts as `WriteAccess.UNKNOWN` (leaving Paste enabled per FR-10), and if a write attempt fails with `STATUS_ACCESS_DENIED` / `STATUS_MEDIA_WRITE_PROTECTED`, the session cache records `READ_ONLY_SERVER` for `(shareId, folderPath)` until refresh/reconnect.
4. **Shared `ClipboardSheetHelper`:** Consolidates the duplicated `showClipboardSheet()` logic (currently copy-pasted across `FileBrowserActivity`, `NetworkBrowserActivity`, and `TabbedBrowserActivity`, and missing from `TwinWindowActivity`) into one reusable helper using existing `bottom_sheet_clipboard.xml`, `dialog_clipboard_tv.xml`, `item_clipboard_slot_page.xml`, `item_clipboard_entry.xml`, and `item_clipboard_entry_tv.xml`, adding Undo snackbar support.
5. **Atomic Navigation Commit:** `NetworkBrowserFragment` and `NetworkBrowserActivity` will pass `targetPath` into `loadDirectory(targetPath)` without mutating `currentPath` or breadcrumbs upfront. Only after `listFiles(targetPath)` succeeds does `currentPath` commit and the header/breadcrumbs update.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/util/TransferOutcomeTracker.kt` — Explicit per-item transfer outcomes & error classification
- **What:** Pure-Kotlin value types and tracker for file operations (Copy, Move, Delete, Rename, Create Folder).
- **Key details:**
  - `enum class ItemStatus { SUCCEEDED, FAILED, SKIPPED, CANCELLED }`
  - `enum class TransferErrorCategory { READ_ONLY_SETTING, READ_ONLY_SERVER, PERMISSION_DENIED, SIZE_MISMATCH, NOT_FOUND, STALE_HANDLE, NETWORK_IO, UNKNOWN }`
  - `data class FailedItem(val name: String, val category: TransferErrorCategory, val rawDetail: String?)`
  - `class TransferOutcomeTracker`: thread-safe counters (`succeededCount`, `skippedCount`, `cancelledCount`, `failedItems: List<FailedItem>`) with `recordSuccess()`, `recordSkipped()`, `recordCancelled()`, `recordFailure(name, throwable)` / `recordFailure(name, category, detail)`.
  - `object TransferErrorClassifier`: `classify(throwable: Throwable?): TransferErrorCategory` inspecting message/cause tokens (`STATUS_ACCESS_DENIED`, `STATUS_MEDIA_WRITE_PROTECTED`, `EACCES`, `EROFS`, `NFS3ERR_ACCES`, `NFS3ERR_ROFS`, `STALE`, `NFS3ERR_STALE`, `permission denied`, `read-only`, `size mismatch`, etc.).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/TransferResultDialogHelper.kt` — Truthful `UFMStandard` completion & error dialog
- **What:** Shared Mobile & TV `UFMStandard` dialog presenter for `TransferOutcomeTracker` results.
- **Key details:**
  - `fun showOutcome(context: Context, anchorView: View?, operationLabel: String, tracker: TransferOutcomeTracker, onSuccessSnackbar: (String) -> Unit)`
  - All succeeded (0 failed, >0 succeeded): calls `onSuccessSnackbar` (e.g., `"Copy complete"`).
  - All skipped (0 failed, 0 succeeded, >0 skipped): neutral skipped snackbar (never `"Copy complete"`).
  - Partial or all failed (`failedCount > 0`): immediately displays a `UFMStandard` glass dialog (`UfmDialogHelper.showConfirmation` / `dialog_confirm_action` & `_tv`) showing counts (succeeded / failed / skipped), primary error cause, and up to **15** failed items formatted as `• filename — localized reason` (plus `"...and N more"` when `failedCount > 15`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/DestinationWritabilityChecker.kt` — Unified per-pane writability check & cache
- **What:** Shared capability checker for Local/SAF and Network/Online destinations with per-`(connectionId, normalizedPath)` caching.
- **Key details:**
  - `enum class WriteAccess { WRITABLE, READ_ONLY_SETTING, READ_ONLY_SERVER, UNKNOWN }`
  - `fun checkLocal(dir: File): WriteAccess` (checks `dir.canWrite()`)
  - `suspend fun checkNetwork(share: NetworkShare, remotePath: String): WriteAccess`:
    1. If `share.readOnly` -> `WriteAccess.READ_ONLY_SETTING`
    2. Check session cache for `(share.id, normalize(remotePath))`
    3. If `share.type == ShareType.NFS` -> calls `NfsShareClient.checkWritable(share, remotePath)` (passive `statvfs` + `access(W_OK)`) and caches result
    4. Otherwise -> `WriteAccess.UNKNOWN`
  - `fun markServerReadOnly(shareId: String, remotePath: String)` (records `READ_ONLY_SERVER` when SMB/other write returns access-denied/read-only error)
  - `fun invalidate(connectionId: String, remotePath: String? = null)` (called on manual refresh, reconnect, or after editing share settings)

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/ReadOnlyDialogHelper.kt` — Dedicated Read-Only dialog (Mobile & TV)
- **What:** Presents the dedicated Read-Only `UFMStandard` dialog (distinct from writable Paste/transfer confirmation dialogs).
- **Key details:**
  - `fun showReadOnlyDialog(context: Context, share: NetworkShare?, access: WriteAccess, onEditReturned: (() -> Unit)? = null)`
  - When `access == READ_ONLY_SETTING` and `share != null` and `share.type != ShareType.DLNA`:
    - Title: `R.string.dialog_readonly_connection_title`
    - Message: `R.string.dialog_readonly_connection_msg` (names `share.name` and explains it is configured as Read-Only)
    - Positive button: `R.string.action_edit_connection` -> launches `NetworkShareEditActivity` with `EXTRA_SHARE_ID = share.id`
    - Negative button: `android.R.string.ok` / `R.string.action_close`
  - When `access == READ_ONLY_SERVER` or `share == null` or DLNA:
    - Title: `R.string.dialog_readonly_folder_title`
    - Message: `R.string.dialog_readonly_server_msg`
    - Single OK/Close button (using `UfmDialogHelper` Mobile & TV glass dialog complying with NFR-05).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/ClipboardSheetHelper.kt` — Shared Mobile & TV multi-slot clipboard UI with Undo
- **What:** Reusable clipboard sheet helper extracted from `FileBrowserActivity.showClipboardSheet()` / `NetworkBrowserActivity.showClipboardSheet()` so Twin Window (and Tabbed/Standalone) share one implementation.
- **Key details:**
  - Reuses existing `bottom_sheet_clipboard.xml` (Mobile), `dialog_clipboard_tv.xml` (TV), `item_clipboard_slot_page.xml`, `item_clipboard_entry.xml`, and `item_clipboard_entry_tv.xml` — zero duplicate layouts.
  - Before removing an item, removing a slot, or clearing all, captures `val snapshot = FileClipboard.snapshot()` and shows a snackbar with `"Undo"` (`FileClipboard.restoreSnapshot(snapshot)`) anchored to the host view.
  - Exposes callbacks: `onPasteAll()`, `onPasteSlot(slotId: Long)`, `onClipboardMutated()`.
  - Preserves TV D-pad focus listeners, yellow focus highlight, and unfocused frosted-glass button readability (NFR-05).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/DirectoryNavigationGuard.kt` — Pure-Kotlin atomic path-commit & double-tap guard
- **What:** Small state machine managing `committedPath` and `inFlightPath` so navigation never updates the path before listing succeeds and never pushes duplicate segments on rapid taps.
- **Key details:**
  - `var committedPath: String`
  - `var inFlightPath: String?`
  - `fun beginNavigation(targetPath: String, forceReload: Boolean = false): Boolean` — returns `false` if `!forceReload && (targetPath == inFlightPath || (inFlightPath == null && targetPath == committedPath))`; otherwise sets `inFlightPath = targetPath` and returns `true`.
  - `fun commitSuccess(targetPath: String): Boolean` — only commits if `inFlightPath == targetPath`; sets `committedPath = targetPath`, clears `inFlightPath`.
  - `fun rollbackFailure(targetPath: String)` — clears `inFlightPath` without touching `committedPath`.

### Unit Tests to Create (`app/src/test/java/za/kilowatch/ultimatefilemanager/`)
- `util/TransferOutcomeTrackerTest.kt` — verifies per-item counting (succeeded/failed/skipped/cancelled), SMB/NFS/local error classification, and >15 failure truncation.
- `storage/FileClipboardDeduplicationTest.kt` — verifies local & remote deduplication by connection + path, accurate `totalItemCount()`, multi-slot behavior, and `snapshot()` / `restoreSnapshot()` Undo.
- `network/DirectoryNavigationGuardTest.kt` — verifies atomic path commit, rollback on failure, same-path suppression, and rapid double-tap suppression (`Movies > A` never becomes `Movies > A > A`).

---

## Files to Modify

### Issue 1 & 2: Transfer Engine, Read-Only Checks & Silent-Failure Fixes

#### `app/src/main/cpp/nfs_jni.c` — Passive NFS writability check
- **What:** Add JNI function `Java_za_kilowatch_ultimatefilemanager_network_LibNfsBridge_nfsCheckWritable(JNIEnv*, jobject, jlong handle, jstring jpath): jint`.
- **Key details:** Calls `nfs_statvfs64(nfs, path, &svfs)` (if `svfs.f_flag & ST_RDONLY` returns `0` = read-only) and `nfs_access(nfs, path, W_OK)` (returns `1` if writable, `0` if `-EACCES`/`-EROFS`, `-1` if unknown/unsupported). Zero probe files created.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/LibNfsBridge.kt`, `LibNfsClient.kt`, `NfsShareClient.kt`
- **What:**
  1. Expose `external fun nfsCheckWritable(handle: Long, path: String): Int` in `LibNfsBridge` -> `LibNfsClient.checkWritable(share, remotePath): DestinationWritabilityChecker.WriteAccess` -> `NfsShareClient.checkWritable(...)`.
  2. **(Issue 5)** In `LibNfsClient.listFiles` (`:508-539`): throw `IOException` on mount failure, `nfsListDir == null`, or JNI `IOException` instead of returning `emptyList()`. Add single automatic retry when `classifyError` returns `STALE_HANDLE`.
  3. **(Issue 5)** Fix `LibNfsClient.stripExportPrefix` (`:152-163`): only strip `share.remotePath` when `path` is an absolute export-prefixed path (not a relative child segment like `"A"` whose name happens to equal `share.remotePath == "/A"`).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/SmbShareClient.kt`
- **What:** In `openOutputStream` (`:259-261`), stop swallowing `smbCloseFile(handleId)` errors via `runCatching` — propagate `IOException` if `Sync()` / `Close()` fails so write errors are never hidden on stream close.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TransferConflictHelper.kt`
- **What:**
  1. Fix `deleteNetworkDirRecursively` (`:1345-1427`): track child delete failures and rethrow on child or final `deleteDir` failure instead of swallowing with `GoRoLog.w`, so `DeleteFlowDialogHelper` truthfully reports failures on read-only shares.
  2. Fix `getRemoteFileSize` (`:1675-1676`): for `ShareType.NFS`, call `NfsShareClient.getFileSize(share, remotePath)` directly (falling back to `listFiles` only if null) so post-write size verification is fast and accurate.
  3. Add shared helper `verifyRemoteWriteSize(share: NetworkShare, remotePath: String, expectedSize: Long)` for `ShareType.SMB` and `ShareType.NFS`: calls `getRemoteFileSize`, throws `IOException("Post-write verification failed: expected $expectedSize bytes, found $actual")` on missing/mismatched size.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkPasteEngine.kt`
- **What:**
  1. Pre-check `DestinationWritabilityChecker.checkNetwork(ctx.destShare, ctx.destPath)` before any conflict check; if read-only, fail immediately without prompting conflict dialogs.
  2. Stop swallowing `mkdir` failures (`:192-206`, `:421-435`): record failure via `session.noteFailure(...)` and skip recursing/deleting source on `MOVE` when `mkdir` or any child failed!
  3. Call `TransferConflictHelper.verifyRemoteWriteSize` after SMB/NFS file writes; on `ACCESS_DENIED`/`EROFS`, call `DestinationWritabilityChecker.markServerReadOnly(...)`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt`
- **What:**
  1. **(Issue 1)** In `performTransfer` (`:1316-2217`):
     - Pre-check destination writability (`DestinationWritabilityChecker`) BEFORE conflict checks (`showConfirmDialog` and `onPasteRequested` check it even earlier and show `ReadOnlyDialogHelper`).
     - Replace swallowed `catch (e: Exception)` blocks (`:1880-1896`, `:1987-1990`, `:2036-2052`, `:2179-2182`) with `TransferOutcomeTracker` recording `SUCCEEDED` / `FAILED` / `SKIPPED` / `CANCELLED`.
     - Never delete `MOVE` source directory/file if `mkdir` or upload/copy failed.
     - Verify post-write size on SMB and NFS destinations via `verifyRemoteWriteSize`.
     - In `finally` (`:2208-2213`), replace unconditional `R.string.copy_complete` snackbar with `TransferResultDialogHelper.showOutcome(...)`.
  2. **(Issue 2)** Gate `onActionRequested("copy"|"move")` (`:1037-1050`), `onPasteRequested` (`:2419-2482`), and `showDeleteConfirm` against `DestinationWritabilityChecker`; show `ReadOnlyDialogHelper` when target is read-only.
  3. **(Issue 3 & 4)** Replace `onPasteRequested` (`:2419-2482`) bare confirmation dialog with `ClipboardSheetHelper.show(...)` (reusing Mobile & TV clipboard layouts, with Undo snackbar, per-item/per-slot delete, and Clear All). Support `targetSlotId` pasting preserving per-`ClipItem` `sourceShareId` and `operation` (removing all `NetworkClipboard` references at `:1326`, `:2420`, `:2427`, `:2436`, `:2468`). Register `FileClipboard.ClipboardChangeListener` so both panes immediately refresh `updatePasteFab()`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt`
- **What:**
  1. **(Issue 1 & 2)** In `onNetworkPasteRequested` (`:2359-2361`) and `performPasteSlots` (`:1927-2187`): pre-check `DestinationWritabilityChecker` (show `ReadOnlyDialogHelper` if read-only), replace swallowed `mkdir` & outer `catch` blocks with `TransferOutcomeTracker`, guard `MOVE` source deletion, verify SMB/NFS post-write size, and present completion via `TransferResultDialogHelper.showOutcome(...)`.
  2. **(Issue 2)** In `showOptionsMenu` (`:2450-2466`): gate "New Folder" / "New File" when active `NetworkBrowserFragment`'s share/folder is read-only (show `ReadOnlyDialogHelper` or disable).
  3. **(Issue 3 & 4)** Remove unused `NetworkClipboard` import (`:56`), delegate `showClipboardSheet()` (`:1496-1632`) to `ClipboardSheetHelper` so Tabbed mode also gets TV support + Undo snackbar.

### Issue 3 & 4: Unified `FileClipboard` & Browser Fragment/Activity Sync

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileClipboard.kt`
- **What:**
  1. Add canonical deduplication key helper on `ClipItem`: `val uniqueKey: String` (`"local:${file.absolutePath}"` for `Local`, `"remote:${sourceShareId}:${file.path}"` for `Remote`).
  2. In `pushLocalSlot`, `addLocalToSlot`, `pushRemoteSlot`, `addRemoteToSlot`: deduplicate incoming items against existing items in the target slot (and remove any duplicate of the same `uniqueKey` in other slots so `totalItemCount()` always counts unique items).
  3. Add `data class Snapshot(val slots: List<Slot>)`, `fun snapshot(): Snapshot`, `fun restoreSnapshot(snapshot: Snapshot)` for Undo support.
  4. Add `fun removeByLocalFile(file: File): Boolean` and `fun removeByRemoteFile(shareId: String, path: String): Boolean` for direct "Remove from clipboard" from Tools menu or Copy badge.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt`
- **What:**
  1. **(Issue 3)** Fix `updatePasteFab()` (`:3508-3510`): replace `FileClipboard.totalItemCount() + (if (hasNet) NetworkClipboard.files.size else 0)` with `FileClipboard.totalItemCount()`.
  2. **(Issue 2)** Check `DestinationWritabilityChecker.checkLocal(currentDir)` in `updatePasteFab()`; when read-only, style `fabPaste` as read-only/disabled and show `ReadOnlyDialogHelper` on click.
  3. **(Issue 4)** In `buildSelectionToolActions` (`:1525+`): if any selected item is in `FileClipboard`, add `"Remove from clipboard"` action (with Undo snackbar); if `FileClipboard.hasItems()`, expose `"Clear clipboard"` action.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt`
- **What:**
  1. **(Issue 3)** Fix `updatePasteFab()` (`:2911-2925`): replace double-counting expression with `FileClipboard.totalItemCount()` only (remove `NetworkClipboard` usage).
  2. **(Issue 2)** Track `currentWriteAccess: WriteAccess` refreshed on directory commit, manual refresh, and reconnect via `DestinationWritabilityChecker.checkNetwork(share, currentPath)`. When `READ_ONLY_SETTING` or `READ_ONLY_SERVER`, keep `fabPaste` visible with read-only/disabled styling and invoke `ReadOnlyDialogHelper.showReadOnlyDialog(...)` on click (instead of `onPasteRequested`). Gate `btnCreateNew` and selection write actions consistently.
  3. **(Issue 4)** In `buildSelectionToolActions` (`:1406+`): add `"Remove from clipboard"` when selected item(s) are in `FileClipboard` (with Undo snackbar) and `"Clear clipboard"` when clipboard is non-empty.
  4. **(Issue 5)** Replace optimistic `currentPath = nextPath` in `onItemClick` (`:871-884`) and `navigateTo` (`:2578-2582`) with `DirectoryNavigationGuard`: pass `targetPath` to `loadDirectory(targetPath)`, ignore duplicate/in-flight taps, commit `currentPath` + `updateSubtitle()` + `onDirectoryChanged` ONLY on `listFiles` success, and rollback (leaving list & header intact + showing error snackbar) on failure.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt`
- **What:**
  1. **(Issue 3)** Remove `object NetworkClipboard` (`:90-145`) and migrate `:438`, `:482`, `:1743`, `:3577` directly to `FileClipboard`.
  2. **(Issue 2)** Track `currentWriteAccess` via `DestinationWritabilityChecker` (refreshed on navigation/refresh/reconnect); in `updatePasteFab()` (`:3539`), keep `fabPaste` visible in read-only/disabled styling when clipboard non-empty and read-only, opening `ReadOnlyDialogHelper` on tap (instead of hiding it silently). Refresh `share` from `NetworkShareRepository` in `onResume()` in case user tapped "Edit Connection" to switch Read-Only -> Read-Write.
  3. **(Issue 4)** Delegate `showClipboardSheet()` (`:6188-6385`) to `ClipboardSheetHelper` (retaining TV + Mobile support and gaining Undo).
  4. **(Issue 5)** Use `DirectoryNavigationGuard` in `onItemClick` (`:1310-1318`), keyboard `onOpen` (`:1364-1372`), and `loadDirectory` (`:3625-3780`): move `updateSubtitle()` & `updateBreadcrumbs()` (`:3640-3641`) to run ONLY after `listFiles` succeeds; rollback `inFlightPath` on error without mutating `currentPath` or breadcrumbs.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`
- **What:** Delegate `showClipboardSheet()` (`:5283-5485`) to `ClipboardSheetHelper` so Standalone local shares the exact same Undo-enabled clipboard sheet, and apply `DestinationWritabilityChecker.checkLocal` read-only Paste FAB styling for read-only local paths.

### Issue 5: Native `libnfs` Paging & Lookup Guard

#### `app/src/main/cpp/libnfs/lib/nfs_v3.c`
- **What:**
  1. In `nfs3_opendir_cb` (`:3018-3042`) and `nfs3_opendir_2_cb` (`:2825-2847`): guard against servers (like WinNFSd) returning `eof == 0` with zero entries or a cookie identical to the previous request cookie — treat as end-of-listing instead of looping/timing out.
  2. In `lookup_missing_attributes` (`:2706-2759`): skip per-entry `LOOKUP3` calls for `.` and `..` (which are always filtered out anyway) to avoid unnecessary WinNFSd first-entry lookup errors.

### Strings & Translations

#### `app/src/main/res/values/strings.xml`
- **What:** Add new translatable string resources for:
  - Dedicated Read-Only dialog (`dialog_readonly_connection_title`, `dialog_readonly_connection_msg`, `dialog_readonly_folder_title`, `dialog_readonly_server_msg`, `action_edit_connection`, `paste_readonly_label`)
  - Transfer outcome & error reasons (`transfer_result_partial_title`, `transfer_result_failed_title`, `transfer_result_summary`, `transfer_result_more_items`, `transfer_err_readonly`, `transfer_err_permission_denied`, `transfer_err_size_mismatch`, `transfer_err_stale_handle`, `transfer_err_not_found`, `transfer_err_network_io`, `transfer_skipped_only`)
  - Clipboard management (`action_remove_from_clipboard`, `action_clear_clipboard`, `clipboard_removed_undo`, `action_undo`)
- **Rule compliance:** Only add new keys (avoid modifying existing English keys unless needed; if any existing English key is modified, delete that key from all `app/src/main/res/values-*/strings.xml` per `AGENTS.md`).

---

## Data Model

```kotlin
// TransferOutcomeTracker.kt
enum class TransferErrorCategory {
    READ_ONLY_SETTING, READ_ONLY_SERVER, PERMISSION_DENIED,
    SIZE_MISMATCH, NOT_FOUND, STALE_HANDLE, NETWORK_IO, UNKNOWN
}
data class FailedItem(val name: String, val category: TransferErrorCategory, val rawDetail: String?)

// DestinationWritabilityChecker.kt
enum class WriteAccess { WRITABLE, READ_ONLY_SETTING, READ_ONLY_SERVER, UNKNOWN }

// FileClipboard.kt (additions)
data class Snapshot(val slots: List<Slot>) // deep-copied slot item lists for Undo
// ClipItem.uniqueKey: "local:${file.absolutePath}" | "remote:${sourceShareId}:${file.path}"
```

---

## Dependencies
- No new third-party dependencies required.
- Uses existing bundled C `libnfs` (`app/src/main/cpp/libnfs`), existing `app/libs/rclone.aar` (Go SMB client), existing `UfmDialogHelper` / `UFMStandard` glass dialogs, and existing JUnit 4 + Robolectric test dependencies (`app/build.gradle.kts:503-505`).

---

## Test Plan

### Automated Unit Tests (`./gradlew testFossDebugUnitTest`)
- **`TransferOutcomeTrackerTest`**:
  - All succeeded -> `isAllSucceeded == true`, `failedCount == 0`.
  - Partial (3 succeeded, 1 failed, 1 skipped) -> skipped is NOT counted as succeeded; `failedItems` has 1 entry with expected `TransferErrorCategory`.
  - All failed -> `succeededCount == 0`, `failedCount == N`.
  - Error classification maps `STATUS_ACCESS_DENIED`, `STATUS_MEDIA_WRITE_PROTECTED`, `EACCES`, `EROFS`, `NFS3ERR_ROFS`, `STALE_HANDLE`, and size-mismatch exceptions accurately.
- **`FileClipboardDeduplicationTest`**:
  - Pushing the same local or remote item twice never increments `totalItemCount()` beyond `1`.
  - Mixed local + remote items across multiple slots report exact unique count.
  - `snapshot()` + `clear()` + `restoreSnapshot()` restores exact slots and counts for Undo.
- **`DirectoryNavigationGuardTest`**:
  - `beginNavigation("A")` followed by `rollbackFailure("A")` keeps `committedPath == ""`.
  - Rapid double-tap `beginNavigation("A")` while `"A"` is in-flight returns `false` on the second call.
  - `beginNavigation("A")` -> `commitSuccess("A")` -> `beginNavigation("A")` (same folder) returns `false`.
- **Existing tests**: Run existing `LibNfsPathTest`, `SmbSessionPoolTest`, `LocalNetworkAndNfsRegressionTest` to confirm zero regressions.

### Manual & Device Verification (Mobile + Android TV)
1. **Issue 1 (Read-Only SMB & NFS):** Paste single file, multi-file batch, and folder into a read-only SMB share (UFM Read-Write + Windows read-only share) and read-only NFS export -> confirm no conflict dialog when known read-only, no "Copy complete", truthful `UFMStandard` error dialog naming cause; verify Move does NOT delete source; verify Delete/Rename/Mkdir report errors.
2. **Issue 2 (Read-Only Connection & Dedicated Dialog):** Set SMB/NFS share to Read-Only in `NetworkShareEditActivity` -> verify Paste FAB stays visible in read-only styling -> tap Paste -> dedicated Read-Only dialog appears with **OK** + **Edit Connection** -> tap **Edit Connection**, switch to Read-Write, return -> Paste becomes writable; verify local pane in Twin Window remains writable throughout.
3. **Issue 3 (Paste Count):** Copy 1 remote file in Twin Window & Tabbed mode -> both panes show `Paste (1)`, never `(2)`. Copy 3 distinct items -> `(3)`. Copy 1 folder -> `(1)`.
4. **Issue 4 (Twin Window Clipboard UI):** Tap Paste in Twin Window -> shared clipboard sheet opens -> remove 1 item -> snackbar shows Undo -> tap Undo -> item & badge return -> Clear All -> both panes immediately drop Copy badges and hide Paste FAB. Verify Tools menu "Remove from clipboard" and "Clear clipboard".
5. **Issue 5 (WinNFSd + haneWIN):** Connect to WinNFSd 2.4.0 -> tap first folder `A` -> opens on first tap with `Movies > A`; rapid double-tap -> still `Movies > A`; simulate error -> stays on `Movies` with error snackbar. Verify haneWIN NFS Server and local copy/single-pane clipboard remain unchanged.
6. **Android TV D-Pad Readability (NFR-05):** Verify focused (yellow highlight + dark text/icons), selected/checked (accent surface + 2dp border + white text), and unfocused (frosted glass outline + crisp white text/icons) on the dedicated Read-Only dialog, transfer summary/error dialog, clipboard sheet, and Tools/overflow menus, including with Colorblind Palette enabled.

---

## Risks & Mitigations
- **SMB server-side read-only cannot be passively queried before first write without rebuilding `rclone.aar`** → Mitigated by FR-10: treat Read-Write SMB shares as `UNKNOWN` until first write, rely on Issue 1 honest error propagation + `smbCloseFile` error surfacing + post-write size check, and cache `READ_ONLY_SERVER` for the folder in the session after the first `ACCESS_DENIED` so subsequent actions in that folder are gated immediately.
- **Native C/JNI edits (`nfs_jni.c`, `nfs_v3.c`) require NDK build** → Mitigated by keeping C changes minimal, null-checked, and verifying full `assembleFossDebug` (which compiles CMake/NDK) before finishing `/implement`.
- **Retiring `NetworkClipboard` touches 16 call sites across 5 files** → Mitigated by auditing all 16 call sites upfront (already enumerated) and migrating every reference to `FileClipboard` in a dedicated task verified by compilation + unit tests.
- **Breaking `MOVE` safety when `mkdir` fails** → Mitigated by gating all `MOVE` source deletions on `itemSucceeded && !hasChildFailure` across `TwinWindowActivity`, `TabbedBrowserActivity`, and `NetworkPasteEngine`.
