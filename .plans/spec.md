# Specification: Network Read-Only Handling, Unified Twin Window Clipboard & NFS Navigation Fixes

## Overview
This specification addresses five user-reported reliability and usability issues discovered during NFS (WinNFSd 2.4.0) and SMB (Windows 11) testing in Twin Window mode, while ensuring consistent behavior across all browser modes and network/online storage types. It establishes truthful outcome reporting for copy and other write operations, proper gating and a dedicated dialog for read-only connections and unwritable destinations, a single shared clipboard with full management in Twin Window, and atomic NFS folder navigation that prevents duplicate breadcrumbs.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes:** All three modes — Standalone, Tabbed, and Twin Window

## User Stories
- As a user copying or modifying files on a network or online share, I want accurate success, partial-failure, or error feedback so that I am never misled into believing data was written when a destination is read-only or an operation failed.
- As a user who configured a network or online connection as Read-Only (or is browsing a read-only server location), I want write actions and Paste to be properly gated and show a dedicated Read-Only dialog instead of writable-destination dialogs so that I immediately understand why writing is blocked.
- As a Twin Window user, I want the Paste count to reflect the exact number of unique items in the clipboard so that it matches single-pane mode and never double-counts items.
- As a Twin Window user, I want to view, remove individual items from, or clear the clipboard directly within Twin Window (with brief Undo support) so that I do not have to leave dual-pane mode to manage copied items.
- As an NFS user connecting to servers such as WinNFSd, I want the first folder in a directory to open on the first tap with an accurate breadcrumb trail so that the header and folder contents never go out of sync or duplicate path segments.

## Functional Requirements

### 1. Truthful File Operation Outcomes & Error Reporting
- **FR-01:** Every file in a copy or transfer operation MUST produce an explicit outcome: `succeeded`, `failed` (with a user-facing reason), `skipped`, or `cancelled`.
- **FR-02:** Permission-denied, read-only, and protocol write errors from all network and online backends (including SMB and NFS) and local storage MUST be propagated to the UI and mapped to clear, human-readable error reasons rather than being swallowed or treated as silent completion.
- **FR-03:** After writing each file on **SMB and NFS** backends, the destination MUST be verified to confirm the file exists and has the expected size; any discrepancy MUST be recorded as a failure.
- **FR-04:** Completion feedback MUST accurately reflect per-item outcomes:
  - **All succeeded:** Show the standard completion message (e.g., "Copy complete").
  - **Partial success:** Immediately display a `UFMStandard` summary dialog reporting how many items succeeded, failed, and skipped, listing up to 15 failed items with their error reasons (plus `"...and N more"` if larger).
  - **All failed:** Immediately display a `UFMStandard` error dialog naming the cause (e.g., no write permission / read-only destination) and failed item summary, never a neutral success toast.
  - **Skipped items:** Never count skipped items as copied or succeeded.
- **FR-05:** Conflict resolution dialogs (such as "Already exists / Keep Both") MUST NOT be shown if the destination is known to be read-only or unwritable.
- **FR-06:** Move, Delete, Rename, and Create Folder operations MUST be audited and use the same honest error propagation and user-facing failure reporting so none of them silently report success on failure.

### 2. Read-Only Connection & Destination Gating
- **FR-07:** Writability checks MUST account for both:
  - The user-configured **Read-Only** connection setting on network share connections (SMB, FTP, SFTP, SCP, NFS, WebDAV, DLNA); Online Storage connections remain Read-Write unless the server denies writes (handled by FR-01 through FR-06).
  - Server-reported or OS-reported write permissions (including local/SAF permissions, SMB share/folder access rights, and NFS read-only export/access checks).
- **FR-08:** When a destination connection is configured as Read-Only (or the current location is known to be unwritable):
  - Standard writable Paste, conflict, or write dialogs MUST NOT be shown.
  - The Paste FAB remains visible in read-only/disabled styling; tapping it (or attempting any write/paste action against a Read-Only connection) MUST present a **dedicated Read-Only dialog** (distinct from the dialog used for connections with write access) clearly informing the user that the connection/location is Read-Only, with an **OK / Close** button plus an **Edit Connection** shortcut button (when read-only is due to the UFM network share setting).
  - Other write actions in that pane (New Folder, Rename, Delete, Move) MUST follow the same read-only gating rule.
- **FR-09:** Writability state MUST be evaluated per pane and per current folder, and refreshed on navigation, manual refresh, and reconnect (with optional caching per connection and folder). A writable pane (such as a local storage pane in Twin Window) MUST remain completely unaffected when the opposite pane is read-only.
- **FR-10:** On a Read-Write connection where server-side write permission cannot be determined reliably without writing, writability MUST be treated as unknown: leave Paste enabled and rely on honest error reporting (FR-01 through FR-06). Temporary probe files MUST NEVER be created on a user's server without explicit consent.

### 3. Single Shared Clipboard & Accurate Paste Count
- **FR-11:** There MUST be a single app-wide clipboard state shared across Standalone, Tabbed, and Twin Window modes, with no per-pane duplicate clipboard copies.
- **FR-12:** Clipboard entries MUST be deduplicated by connection/storage identity plus path so the same item cannot be added or counted twice.
- **FR-13:** Paste button counts in all browser modes MUST be derived solely from the shared clipboard and match single-pane behavior (1 item shows `(1)`, N distinct items show `(N)`, and a copied folder counts as 1 item).

### 4. Clipboard Management in Twin Window
- **FR-14:** Twin Window MUST reuse the existing single-pane clipboard list UI (rather than introducing a separate duplicate UI) to allow inspecting queued items, removing individual items, and clearing all items without leaving Twin Window.
- **FR-15:** Twin Window MUST expose clipboard removal actions in the following places:
  - Opening the shared clipboard list from the Paste area (with per-item removal and "Clear all").
  - "Clear clipboard" in the overflow menu whenever the clipboard is non-empty.
  - "Remove from clipboard" in the Tools menu or via the Copy badge on an item already in the clipboard.
- **FR-16:** Removing one or more items or clearing the clipboard MUST immediately update both Twin Window panes (and any other active views): Copy badges disappear from thumbnails/items, the Paste count updates accurately, and Paste hides when the clipboard becomes empty.
- **FR-17:** Removing items from or clearing the clipboard MUST offer a brief Undo action (such as a snackbar with Undo) that restores the removed items and immediately updates badges and counts.
- **FR-18:** Preserve UFM's existing **multi-slot clipboard (up to 10 slots)** across Standalone, Tabbed, and Twin Window modes, retiring the duplicate legacy network clipboard store so counts are never doubled and reusing the existing slot picker (per-slot delete + Clear All) in Twin Window.

### 5. NFS Navigation State & WinNFSd First-Folder Handling
- **FR-19:** Directory navigation MUST commit the new path and update the header/breadcrumb ONLY after the directory listing succeeds. If listing fails, the user MUST remain on the previous directory and see an error message so the header and content can never disagree.
- **FR-20:** Navigating to the current folder or rapidly tapping the same folder while a load is in flight MUST result in at most one navigation and MUST NEVER push duplicate segments onto the breadcrumb path.
- **FR-21:** NFS directory listing and open handling MUST:
  - Identify `.` and `..` entries by name rather than by position in the listing.
  - Perform a follow-up lookup if a directory entry arrives without a file handle or attributes instead of failing silently.
  - Respect protocol paging cookies, verifiers, and the end-of-listing flag.
  - Handle errors cleanly on first open, including retrying or refreshing stale handles where applicable.
- **FR-22:** Opening the first folder (e.g., `A`) on a WinNFSd 2.4.0 server MUST succeed on the first tap with an accurate breadcrumb (e.g., `Movies > A`), while preserving existing working behavior with haneWIN NFS Server.

## Non-Functional Requirements
- **NFR-01 (No Regressions):** Existing working workflows — local copy/move, single-pane clipboard, and NFS browsing/transfers with haneWIN NFS Server — MUST remain unaffected.
- **NFR-02 (Non-Intrusive Probing):** Read-only detection MUST NEVER write temporary test/probe files to remote servers without user consent.
- **NFR-03 (Cross-Mode Consistency):** Shared clipboard state, writability checks, and honest error handling MUST be unified across Standalone, Tabbed, and Twin Window modes so behavior cannot diverge.
- **NFR-04 (Localization):** All new or updated UI strings (Read-Only dialog text, error reasons, clipboard removal labels, Undo prompts) MUST use translatable string resources, and any modified English strings MUST have stale non-English translations cleaned up.
- **NFR-05 (Android TV Focus & Button Readability Standard):** Every focusable control and dialog touched by these changes on Android TV (including the dedicated Read-Only dialog, transfer error/partial-failure dialogs, Paste controls, shared clipboard list items, per-item remove icons, Clear All, Undo actions, and overflow/Tools menu items) MUST satisfy:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
  - **Selected / Checked State (Unfocused):** Active selected/checked controls visibly highlighted even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette).
  - **Unfocused State:** Clearly readable with a visible frosted glass surface/outline and crisp bright white text and icons — never static dark/black or low-contrast greyish text on a near-transparent dark background.
- **NFR-06 (Testability):** Automated unit tests MUST be added or updated (where test infrastructure exists) covering per-file outcome aggregation, clipboard deduplication/count, and navigation path commit/deduplication guards.

## Edge Cases & Error States
- **Read-Only Connection vs. Server-Enforced Read-Only:** A connection set to Read-Only in UFM triggers the dedicated Read-Only dialog immediately without contacting the server for write conflict checks. A connection set to Read-Write in UFM pointing to a server-enforced read-only SMB share or NFS export detects read-only where supported, or reports the exact server permission-denied error on write attempt without showing "Copy complete".
- **Partial Batch Failure:** Copying 5 files where 3 succeed, 1 fails with permission denied, and 1 is skipped reports 3 succeeded and 1 failed (not 4 succeeded), with a concise details view naming the failed item and reason.
- **Mixed Twin Window Panes:** One pane on a read-only network share and the other on writable local storage — Paste and write actions are gated only on the read-only pane while working normally on the local pane.
- **Duplicate Copy Triggers:** Copying an item already in the clipboard or triggering Copy across panes never creates duplicate entries or inflates the Paste count.
- **Undo Clipboard Removal:** Undoing a single-item removal or Clear All immediately restores the item(s), Copy badges, and Paste count across both panes.
- **Rapid Double-Tap / Slow NFS Server:** Tapping an NFS folder twice before the first listing returns triggers only one navigation and produces `Movies > A`, never `Movies > A > A`.
- **WinNFSd First-Entry Quirk:** When WinNFSd omits attributes/handle on the first entry or orders `.`/`..` unexpectedly, the entry is resolved via lookup and opens on the first tap.
- **Post-Write Size Mismatch:** If a remote write reports no exception but the resulting file is missing or truncated, it is treated as a failed copy with an explicit error reason.

## Out of Scope
- An optional manual "test write access" action that writes and deletes a probe file on servers whose write permissions cannot be detected passively.
- A full scrollable per-item error report UI for very large batch copies (hundreds or thousands of items).
- Adding a Read-Only connection toggle to local device storage.

## Success Criteria
- [ ] Pasting into a read-only SMB or NFS destination never displays "Copy complete" and never shows a conflict dialog when the destination is known to be unwritable; instead it shows a clear error naming the cause.
- [ ] Move, Delete, Rename, and Create Folder report truthful errors on read-only or failing destinations instead of silently succeeding.
- [ ] Post-write verification catches missing or size-mismatched destination files and reports them as failures.
- [ ] Network and online connections configured as Read-Only gate Paste and write actions and display a dedicated Read-Only dialog (distinct from writable-destination dialogs) when write/paste is attempted.
- [ ] Server-enforced read-only folders gate Paste per pane (refreshing on navigation, refresh, and reconnect) without affecting writable panes and without writing temporary probe files.
- [ ] Copying 1 file in Twin Window displays `Paste Here (1)` (not `(2)`), and counts match single-pane and Tabbed modes for single files, multiple distinct items, and folders.
- [ ] In Twin Window, users can open the shared clipboard list from the Paste area, remove individual items, clear all items (also from the overflow menu), or remove via Tools/Copy badge, with immediate two-pane sync and brief Undo support.
- [ ] On WinNFSd 2.4.0, tapping the first folder opens it on the first tap with breadcrumb `Movies > A` (no duplicate `Movies > A > A`); rapid double-taps do not duplicate breadcrumbs; failed listings keep the user on the current folder with an error message.
- [ ] Local copy/move, single-pane clipboard, and haneWIN NFS Server behavior remain regression-free.
- [ ] On Android TV, all affected dialogs, buttons, clipboard controls, and menu items meet the Focused (yellow highlight + dark text/icons), Selected/Checked (accent surface + 2dp border + white text), and Unfocused (frosted glass outline + crisp white text/icons) readability standards, including with Colorblind Palette enabled.
