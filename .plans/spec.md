# Specification: Empty Folder Cleaner (Issue #69)

## Overview
GitHub Issue #69 requests an empty folder cleaning tool that finds and deletes empty folders as well as folders containing only a `.nomedia` file. Over time, uninstalled apps, moved media, and file transfers leave behind cluttering empty directory trees and orphaned `.nomedia` placeholders across internal storage, SD cards, and USB drives. This feature provides a fast, safe, preview-first empty folder cleaner accessible both at the whole-drive level (via Storage Analyzer) and at the folder level (via the File Browser selection Tools FAB and Floating Quick Action Bar), working uniformly on both indexed and non-indexed local storages.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon Appstore, FOSS / F-Droid)
- **Browser Modes (if applicable):** Standalone, Tabbed, and Twin Window (for local & SAF folder-level cleaning), plus Storage Analyzer (for whole-drive cleaning)

## User Stories
- As a Mobile or Android TV power user, I want to scan an entire local drive (Internal, SD Card, or USB OTG) for empty folders from Storage Analyzer—whether the drive is indexed or not—so that I can clean up leftover clutter in one place.
- As a user browsing local files in Standalone, Tabbed, or Twin Window mode, I want to run the Empty Folder Cleaner on a selected folder (or the current folder) from the Tools FAB or Floating Quick Action Bar so that I can tidy up a specific directory tree without scanning the whole device.
- As a user, I want folders containing only a `.nomedia` file (and nested folders that become empty once their empty/`.nomedia`-only children are removed) to be detected and clearly labeled so that I know exactly what will be removed.
- As a user who intentionally uses `.nomedia` files or relies on standard Android folders, I want to toggle `.nomedia`-only inclusion and standard top-level folder protection, review every matched folder in a checklist, and confirm before permanent deletion so that I never lose important folders or files.
- As a user with automatic storage indexing enabled, I want deleted empty folders to be immediately reflected in search and storage reports without needing a manual re-index.

## Functional Requirements
- **FR-01 (Entry Point — Storage Analyzer & Storage Switcher):** Users must be able to launch a dedicated Empty Folder Cleaner screen from an action card/button inside Storage Analyzer (working on both indexed and non-indexed drives). When opened at the drive level, the screen must include a storage/drive selector so users can switch between any available local storage volume.
- **FR-02 (Entry Point — File Browser):** Users must be able to launch the Empty Folder Cleaner when **1 folder is selected** from the Tools FAB and Floating Quick Action Bar across Standalone, Tabbed, and Twin Window local/SAF browsers (exact trigger parity with Find Duplicates and Find Large Files, without requiring the drive to be indexed), strictly respecting the long-press / Toolbar Icons show/hide rules.
- **FR-03 (Toolbar Customization):** The File Browser quick action for Empty Folder Cleaner must be user-toggleable in Toolbar Icons settings, consistent with other browser tools.
- **FR-04 (Storage Coverage):** Scanning and cleaning must support all local storage types: Internal Storage, removable SD cards (including SAF-backed volumes), and USB OTG drives, on both indexed and non-indexed volumes.
- **FR-05 (Live Ground-Truth Detection):** Detection must inspect the live storage contents directly (rather than relying on cached index state) so results are accurate even when files were added or removed by other apps or on unindexed drives.
- **FR-06 (Empty & `.nomedia`-Only Classification):** The scanner must identify:
  1. **Directly empty folders** (containing zero files and zero subfolders).
  2. **`.nomedia`-only folders** (containing only a `.nomedia` file and no other files or non-empty subfolders), controlled by a user-visible option enabled by default.
  3. **Nested empty folders** (folders whose entire subtree consists exclusively of empty folders and, when enabled, `.nomedia` files).
- **FR-07 (Protected & Excluded Folders):**
  - Always exclude restricted Android app/system directories (`Android/data`, `Android/obb`, `Android/media`) and UFM's own internal directories (such as Recycle Bin and Vault).
  - Exclude standard top-level Android user directories (`DCIM`, `Pictures`, `Movies`, `Music`, `Download`, `Documents`, `Alarms`, `Notifications`, `Ringtones`, `Podcasts`, `Audiobooks`, `Recordings`) by default, with a user-visible toggle to include them if desired.
  - When scanning a specific user-selected folder, include the target folder itself in the results (checked by default) if it is empty or becomes empty; never include or delete a storage volume root (e.g., `/storage/emulated/0`).
- **FR-08 (Live Scan Progress & Cancellation):** While scanning, the UI must display live progress (e.g., folders scanned and empty folders found so far) and allow the user to cancel an in-progress scan cleanly at any time.
- **FR-09 (Preview & Selection List):** Before any deletion occurs, results must be presented in a reviewable list showing each candidate folder's name, full location path, and a clear classification badge (`Empty`, `.nomedia only`, or `Nested empty`). Nested empty chains (`A/B/C`) are shown as individual selectable rows with smart parent/child checkbox synchronization (unchecking a child auto-unchecks its ancestor; checking an ancestor auto-checks its descendants). Users can Select All / Deselect All or toggle rows manually (row tap / TV D-pad Select toggles selection, with a secondary action to open/inspect the folder in the browser), accompanied by a live selected-count summary.
- **FR-10 (Confirmation & Permanent Deletion):** Deleting selected folders must require explicit user confirmation showing the count of folders (and `.nomedia` files, if any) to be permanently removed. Empty folders are deleted permanently rather than sent to the Recycle Bin.
- **FR-11 (Safe Bottom-Up Deletion):** Deletion must proceed bottom-up (deepest subfolders first) and re-verify each folder at deletion time so that a folder is never deleted if a non-`.nomedia` file or non-empty child appeared after the scan completed.
- **FR-12 (Deletion Summary & Error Reporting):** After cleaning completes, display a clear summary of how many folders were deleted, how many were skipped (e.g., became non-empty or permission denied), and refresh the remaining list cleanly.
- **FR-13 (Post-Cleanup Index Synchronization):** When folders are deleted on an indexed volume, the local search index must be automatically updated to remove the deleted folders and `.nomedia` entries.
- **FR-14 (Mobile & Android TV Usability):** All screens, dialogs, toggles, lists, and action buttons must follow UFM's Mobile and Android TV interaction patterns, including full D-pad navigation and focus visibility on Android TV.
- **FR-15 (Localization & Settings Backup):** All user-facing text must be translatable (no hardcoded English strings), and any persisted user preferences for the cleaner (such as default toggle states) must be registered in Settings Backup & Restore.

## Non-Functional Requirements
- **NFR-01 (Performance):** Scanning a typical local storage volume (10,000–50,000 entries) should complete within a few seconds without blocking the UI thread or causing ANRs.
- **NFR-02 (Data Safety):** Zero false-positive deletions of non-empty folders. Unreadable directories, permission errors, and concurrent file writes by other apps must fail safe (skip rather than delete).
- **NFR-03 (Symlink Safety):** Symbolic links and mount-point loops must never be followed during traversal or deletion.
- **NFR-04 (Memory Efficiency):** Large directory trees (100,000+ entries) must be scanned without causing OutOfMemoryError.
- **NFR-05 (Storage Permission & SAF Compliance):** Must handle Android 11+ scoped storage / Manage All Files permissions and SAF tree permissions gracefully without crashing.
- **NFR-06 (Accessibility & TV Focus):** All interactive elements must have clear labels, legible contrast, and predictable D-pad focus order on Android TV.

## Edge Cases & Error States
- **Unreadable / Permission-Denied Folders:** Directories that cannot be listed (e.g., restricted `Android/data` subtrees or missing SAF permission) must be treated as **non-empty / unknown**, never as empty, and must prevent their parent folder from being flagged as empty.
- **Concurrent File Creation (TOCTOU):** If another app creates a file inside a candidate folder between scan and delete, deletion of that folder (and its ancestors) must fail safely and report the folder as skipped without deleting the new file.
- **Deeply Nested Empty Chains:** A chain like `A/B/C/D/` where only `D/` is empty (or contains `.nomedia`) must be handled cleanly without requiring the user to run multiple passes; if the user unchecks `A/` but keeps `B/C/D/` checked, only `B/C/D/` are deleted and `A/` remains.
- **Folder Containing `.nomedia` + Other Hidden Files:** A folder containing `.nomedia` AND another hidden file (e.g., `.git`, `.env`, `.thumbnails`, `.DS_Store`) is **not** empty and must **not** be flagged.
- **`.nomedia` Directory Edge Case:** If an entry named `.nomedia` is somehow a subdirectory rather than a file, it must be treated as a normal directory, not a `.nomedia` file.
- **Read-Only or Unmounted Storage:** If an SD card or USB drive is read-only or disconnected mid-scan or mid-delete, the operation must abort gracefully with a clear error message.
- **Zero Results Found:** When no empty folders are found in the target scope, display a clear empty-state message confirming the storage/folder is already clean.
- **Cancelled Scan / Cancelled Delete:** Cancelling mid-scan discards partial work cleanly; cancelling mid-delete stops further deletions safely and reports how many folders were already deleted before cancellation.
- **Missing Permissions:** If required storage or SAF write permission is missing, inform the user clearly instead of failing silently.

## Out of Scope
- Cleaning empty folders on Network or Cloud storage (SMB, FTP, SFTP, WebDAV, RClone).
- Deleting non-`.nomedia` hidden files or cache/junk files (e.g., `.thumbnails`, `Thumbs.db`, `.DS_Store`, `.tmp`, log files — handled separately by Junk & Old analysis).
- Scheduled / automatic background empty-folder deletion without user confirmation.
- Sending deleted empty folders to the Recycle Bin / Trash.
- Root or Shizuku privileged deletion inside restricted `/data` or `Android/data` system directories.

## Success Criteria
- [ ] Users can scan and clean empty folders from Storage Analyzer on both indexed and non-indexed local drives (Internal, SD Card/SAF, USB OTG).
- [ ] Users can launch Empty Folder Cleaner on a folder from the Tools FAB and Floating Quick Action Bar in Standalone, Tabbed, and Twin Window local/SAF browsers.
- [ ] Directly empty folders, `.nomedia`-only folders (when toggle is ON), and nested empty folder chains are accurately detected in a single scan and removed in a single pass.
- [ ] Unreadable folders, protected `Android/` & UFM internal folders, and folders containing any non-`.nomedia` file (including hidden files) are never deleted.
- [ ] Standard top-level Android folders (`DCIM`, `Download`, etc.) are protected by default and only included when the user explicitly toggles them on.
- [ ] Concurrent writes during deletion never cause data loss (folder is skipped safely).
- [ ] On indexed volumes, deleted folders are automatically removed from the search index.
- [ ] The entire flow works smoothly on both Mobile (touch) and Android TV (D-pad) across Google, Amazon, and FOSS flavours.
