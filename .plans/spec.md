# Specification: Resilient Missing-File Handling Across Background Local-File Read Workflows

## Overview
Prevent application crashes caused by vanished, deleted, moved, or inaccessible local files (`ENOENT` / file-not-found errors) during background read operations — such as the reported crash when attempting to read a local `.opus` audio file that no longer existed on storage. Across all background local-file read workflows, batch operations must safely skip missing files and report a clear completion summary, while single-file user actions must surface a friendly, non-crashing error message.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes:** All (Standalone, Tabbed, Twin Window) plus standalone background tools, media/audio utilities, sync, backup, and indexing workflows

## User Stories
- As a power user running a batch operation (copy, move, upload, sync, archive, duplicate scan, checksum/hashing, encryption, backup, or storage indexing), I want the operation to continue when one or more source files are deleted or moved externally mid-operation, so that my entire batch does not crash and I receive a clear summary of skipped files.
- As a user opening, playing, tagging, previewing, or running a single-file tool on a file that was just removed or renamed outside the app (such as a chat voice note or temporary media file), I want to see a clear, localized error message instead of an app crash, and have stale list entries cleaned up or refreshed when applicable.
- As an Android TV user viewing any error or batch-completion summary dialog, I want every button and interactive control to remain clearly readable and navigable with a D-pad in both focused and unfocused states.

## Functional Requirements
- **FR-01 — No Unhandled Missing-File Crashes in Background Reads:** Every background workflow that opens or reads local files (including file transfers/copy/move/upload, folder/cloud sync, archive creation/extraction, duplicate and similarity scanning, audio/media metadata and cover-art reading, thumbnail generation, encryption/vault operations, auto-backup, and storage indexing) must gracefully handle files that disappear or cannot be opened between discovery/listing and actual read time (TOCTOU race conditions) without terminating the app.
- **FR-02 — Batch Operation Skip & Continue:** When a file is missing or unreadable during a multi-file or folder-level background operation, the operation must skip the missing item, continue processing all remaining valid items, and avoid leaving partial, corrupted, or orphaned output files for the skipped item.
- **FR-03 — Batch Completion Summary:** When a user-initiated batch operation completes after skipping one or more missing files, the user must be informed via a clear, localized summary indicating how many items succeeded and how many were skipped because they could not be found (or showing a clear failure message if all selected items were missing).
- **FR-04 — Single-File Action Graceful Error Feedback:** When a user triggers a single-file action (such as opening, playing, inspecting properties, editing audio tags, sharing, compressing, encrypting, or running a single-file tool) on a file that no longer exists, the app must not crash and must display a concise, localized message explaining that the file could not be found.
- **FR-05 — Silent Background Maintenance Workflows:** Non-interactive background workflows (such as automatic indexing, thumbnail/cover-art loading, recent-file refreshes, and favorite folder badge scans) must silently skip missing files without crashing, without displaying disruptive error popups, and without poisoning caches or leaving stale entries behind where applicable.
- **FR-06 — Stale Entry Cleanup / Refresh:** When a missing file is encountered in user-visible lists (such as recent files, search results, or active browser panes), the app should avoid repeatedly crashing on the same stale entry and refresh or prune the stale state where appropriate.
- **FR-07 — Cross-Container Consistency:** Missing-file handling and user feedback for browser-initiated actions must behave consistently across Standalone, Tabbed, and Twin Window browser modes on both Mobile and Android TV.
- **FR-08 — Android TV Dialog & Control Readability:** Any error, warning, or batch-summary dialog presented on Android TV must follow the Android TV Focus & Button Readability Standard:
  - **Focused state:** Standard yellow focus highlight (respecting the active Colorblind Palette and leading-edge focus marker) with high-contrast dark text and icons.
  - **Selected / Checked state (unfocused):** Accent-tinted surface with a bright accent border and crisp white text so active selection remains visible while unfocused.
  - **Unfocused state:** Frosted glass surface with visible outline and bright white text/icons — never unreadable dark or low-contrast text on a dark translucent surface.

## Non-Functional Requirements
- **NFR-01 — Zero Regression in Throughput:** Defensive existence/error handling must not introduce redundant full-directory scans or noticeable I/O overhead during large transfers, scans, or indexing runs.
- **NFR-02 — Clean Resource & Cancellation Lifecycle:** When a missing-file error occurs, any partially opened streams, temporary staging files, or background locks must be released promptly, and user-initiated cancellation must continue to propagate cleanly without being misreported as a missing-file error.
- **NFR-03 — Diagnostic Observability:** Missing-file skips in background workers should be logged at a non-fatal level with sanitized context so future diagnostics can distinguish expected external deletions from real bugs without flooding crash reports.
- **NFR-04 — Localization & Accessibility:** All user-facing error toasts, notifications, and summary messages must be localized (no hardcoded untranslated strings) and accessible to screen readers (TalkBack).

## Edge Cases & Error States
- **TOCTOU Vanishing File:** A file exists when a folder is enumerated or selected, but is deleted, moved, or renamed by another app (e.g., messaging app cleanup, gallery deletion, sync client) milliseconds before the background worker opens it.
- **Transient / Ephemeral Media Files:** Voice notes (`.opus`), camera bursts, or downloaded attachments that are removed while thumbnailing, audio tagging, indexing, or media scanning is in flight.
- **All Items Missing in a Batch:** Every file in a user's multi-selection is deleted before a batch copy/archive/upload starts — the operation must complete cleanly with a clear "nothing processed / files not found" message rather than hanging, crashing, or producing an empty/corrupt archive.
- **Dangling Symlinks or Unmounted Removable Storage:** A path appears in a listing (such as a broken symlink or a detached SD card / USB OTG drive) and fails to open with `ENOENT` or I/O error mid-operation.
- **Concurrent Modification Across Twin Window / Tabs:** A user deletes or moves a file in one pane or tab while another pane, tab, or background task is reading or previewing it.
- **Interrupted / Cancelled Operations:** User cancels a running batch operation; cancellation must not be swallowed or misreported as a missing-file skip.

## Out of Scope
- Recovering or restoring files that were permanently deleted outside of Ultimate File Manager Pro.
- Changing Android scoped storage permissions or adding new storage permission prompts.
- Redesigning existing batch progress dialogs or browser layouts beyond ensuring missing-file feedback and Android TV focus/readability compliance.
- Network-only server-side outages or authentication failures (covered by existing network error handling, except where local temporary/staged files are read).

## Success Criteria
- [ ] Opening or reading a vanished local file (such as a deleted `.opus` file) in any background read workflow never causes an uncaught `FileNotFoundException` crash on Mobile or Android TV across Google Play, Amazon, and FOSS builds.
- [ ] Batch operations (copy/move/upload, sync, archive, duplicate scan, encryption, backup) skip files that vanish mid-operation, complete processing of all remaining valid files, clean up any partial output for skipped items, and report a clear localized summary of skipped items.
- [ ] Single-file actions on a vanished file display a clear localized error message without crashing across Standalone, Tabbed, and Twin Window modes.
- [ ] Silent background workflows (indexing, thumbnailing, cover-art extraction, badge scanning) skip vanished files without crashing or surfacing intrusive error dialogs.
- [ ] Any error or summary dialog shown on Android TV passes visual verification for Focused (yellow highlight + dark text/icons), Selected/Checked (unfocused), and Unfocused (frosted glass + bright white text/icons) readability, including Colorblind Palette support.
- [ ] Automated unit tests cover vanishing-file (`ENOENT`) scenarios for batch skip-and-continue, single-file error reporting, and clean cancellation propagation.
