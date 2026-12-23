# Specification: Background Tasks View Page

## Overview
Ultimate File Manager Pro users run long-running file, archive, network, download, and vault operations that can easily outlast a single dialog or screen visit. This specification defines a unified **Background Tasks** view page — accessible from persistent progress notifications and a new dedicated section in Settings — where users can monitor, pause, resume, cancel, retry, and resolve conflicts across multiple concurrent background operations on both Mobile and Android TV.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV.
- **Store Flavours:** All store flavours — Google Play, Amazon, and FOSS (F-Droid).
- **Browser Modes (if applicable):** All three — Standalone, Tabbed, and Twin Window browsers (operations initiated from any mode surface identically in the unified Background Tasks view).

## User Stories
- As a **power user**, I want a single Background Tasks view page where I can see all active, paused, waiting-for-conflict, completed, failed, and cancelled operations (Copy, Move, Extract, Compress, Delete, Network/Cloud/FTP/SMB transfers, HTTP/file downloads, and Vault encrypt/decrypt) in one place.
- As a **user running multiple large operations**, I want to pause, resume, and cancel individual tasks independently — as well as Pause All, Resume All, and Cancel All — without losing track of each task's progress, speed, or remaining items.
- As a **user whose background copy, move, extract, or transfer hits a duplicate file**, I want only the affected task to pause and ask for conflict resolution (Overwrite, Skip, Rename / Keep Both, with an Apply to All option) while my other tasks keep running uninterrupted.
- As a **user multitasking across apps or screens**, I want persistent progress notifications with quick Pause/Resume and Cancel controls, where tapping the notification opens the Background Tasks view page directly.
- As a **user looking for my tasks later**, I want a new dedicated section in Settings where I can open the Background Tasks view page at any time, even when no notification is currently visible.
- As a **user reviewing finished work**, I want completed, failed, and cancelled tasks to stay visible for the current session with Retry (for failed tasks) and Clear History controls.
- As an **Android TV user**, I want the Background Tasks view page, the new Settings section, and any conflict resolution dialogs to be fully navigable and clearly readable with a D-pad remote.

## Functional Requirements

### Unified Task Coverage
- **FR-01 (Supported Operations):** The Background Tasks view page must display and manage all of the following long-running operation types in a single unified list:
  - Local and SAF file operations: **Copy**, **Move**, **Delete**
  - Archive operations: **Extract**, **Compress**
  - **Network / Cloud / FTP / SMB** transfers (uploads, downloads, remote copy/move)
  - **HTTP / file downloads**
  - **Vault** encrypt and decrypt operations
- **FR-02 (Cross-Mode Aggregation):** Tasks started from Standalone, Tabbed, or Twin Window browsers (including either pane in Twin Window), as well as from archive viewers, download flows, or Vault screens, must all report into the same unified Background Tasks view.

### Entry Points & Settings Section
- **FR-03 (Notification Tap Entry):** Tapping any ongoing, paused, conflict-waiting, or summary background task notification must open the Background Tasks view page directly (bringing the affected task into focus/visibility when applicable).
- **FR-04 (New Settings Section):** Add a new dedicated **Background Tasks** section in Settings (on both Mobile and Android TV) containing an entry to open the Background Tasks view page directly, so users can inspect active, paused, or session-history tasks even when notifications are dismissed or unavailable.

### Task List & Status Presentation
- **FR-05 (Task Grouping & Ordering):** Tasks must be clearly grouped or ordered by state so urgent items surface first:
  1. **Needs Attention / Conflict**
  2. **Active / Running**
  3. **Paused**
  4. **Completed / Failed / Cancelled** (current session history)
- **FR-06 (Per-Task Details):** Each task card/row must display:
  - Operation type icon and clear label (e.g., Copy, Move, Extract, Compress, Delete, Download, Upload, Encrypt, Decrypt)
  - Task title / summary (source item name or count, and destination when applicable)
  - Current status badge (Running, Pausing, Paused, Waiting for Conflict, Completed, Failed, Cancelled)
  - Progress bar and percentage (or indeterminate indicator when total size/count is unknown)
  - Current item name (when active), processed vs. total bytes and/or item count
  - Transfer/processing speed and estimated time remaining (ETA) when measurable
  - Clear failure or cancellation reason when in a Failed or Cancelled state
- **FR-07 (Empty State):** When no active, paused, or session-history tasks exist, the page must show a clear, friendly empty state explaining that long-running background operations will appear here.

### Concurrency & Controls
- **FR-08 (Concurrent Execution):** Multiple tasks must be able to run concurrently, with independent state, progress updates, pause/resume flags, and error/conflict handling.
- **FR-09 (Per-Task Controls):** Each task must expose context-appropriate controls:
  - **Running:** Pause, Cancel
  - **Paused:** Resume, Cancel
  - **Waiting for Conflict:** Resolve Conflict, Cancel
  - **Failed:** Retry, Dismiss/Remove
  - **Completed / Cancelled:** Dismiss/Remove
- **FR-10 (Bulk Controls):** Provide page-level bulk actions for **Pause All** (when one or more tasks are running), **Resume All** (when one or more tasks are paused), **Cancel All** (when active/paused/waiting tasks exist, with confirmation), and **Clear History** (removes completed, failed, and cancelled tasks without affecting active/paused/waiting tasks).
- **FR-11 (Safe Pause & Resume Semantics):** Pausing a running task must halt further work safely without corrupting destination files or losing already-completed progress.
  - Operations supporting mid-file/stream pause should resume from the paused point when safe.
  - Operations where mid-item interruption is unsafe or unsupported (such as Delete, Compress, or Extract of certain archive formats) must cleanly pause at the next safe item boundary, show a `Pausing...` transitional state until stopped, and resume from the next remaining item.
- **FR-12 (Cancel Safety):** Cancelling an active or paused task must ask for confirmation (or clearly prevent accidental cancellation on single tap), stop work cleanly, avoid corrupting partially written destinations, and report the task as Cancelled in session history.

### Conflict Resolution
- **FR-13 (Non-Blocking Per-Task Conflict Handling):** When a task encounters a file/folder name conflict (e.g., destination already exists), only that task must pause in the **Waiting for Conflict** state. Other concurrent tasks must continue running normally.
- **FR-14 (Conflict Resolution UI & Options):** Users must be able to resolve a conflict directly from the Background Tasks view page (and via the notification tapping into it). The conflict resolution prompt must show the conflicting item name, relevant source vs. destination metadata (such as size and modified date when available), and provide:
  - **Overwrite / Replace**
  - **Skip**
  - **Rename / Keep Both**
  - **Apply to all remaining conflicts in this task** toggle/checkbox
  - **Cancel task** option
- **FR-15 (Resolution Continuity):** Once resolved, the task must automatically resume from the conflicted item using the chosen resolution. If "Apply to all" was selected, subsequent conflicts in that same task are resolved automatically without pausing again.

### Persistent Progress Notifications
- **FR-16 (Persistent Ongoing Notification):** While one or more tasks are running, paused, or waiting for conflict, the app must display persistent progress notification(s) that remain visible while the user switches screens or leaves the app.
- **FR-17 (Notification Quick Actions):** Progress notifications must provide quick controls (Pause/Resume and Cancel) for active/paused tasks and a clear prompt (e.g., "Conflict — Tap to resolve") when a task requires attention.
- **FR-18 (Completion & Failure Summary Notifications):** When a task finishes, fails, or is cancelled, its notification must update to reflect the final outcome and allow tapping to open the Background Tasks view page. Dismissing a finished notification must not interrupt any other still-running tasks.
- **FR-19 (Notification Permission Handling):** On Android versions requiring runtime notification permission, if permission is denied, tasks must still run reliably and remain fully controllable from the Background Tasks view page via Settings.

### Session History & Lifecycle
- **FR-20 (Session Retention):** Completed, failed, and cancelled tasks must remain visible in the Background Tasks view for the current app/service session so users can review outcomes, retry failed tasks, or clear history manually.
- **FR-21 (Alive-Service Survival):** Running and paused tasks must remain tracked and controllable while the app or background execution service remains alive, even if the user closes the Background Tasks page, switches browser tabs/modes, or backgrounds the app.

### Android TV Focus, Selection & Unfocused Readability Compliance
- **FR-22 (Android TV Focused State):** Every focusable item on the Background Tasks view page, in the new Settings section, and in conflict/confirmation dialogs on Android TV (including task cards, Pause/Resume/Cancel/Retry/Resolve buttons, bulk action buttons, Clear History, and conflict dialog options) must display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
- **FR-23 (Android TV Selected / Checked State — Unfocused):** Every selectable, checkable, or toggleable TV control (such as the "Apply to all" checkbox/toggle in conflict resolution or any filter/selection chip) must visibly highlight its active selection even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting the active Colorblind Palette) so the user can always distinguish both the active selection and current D-pad focus.
- **FR-24 (Android TV Unfocused State — Buttons & Controls):** Every unfocused TV button and interactive control must remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons (matching the Cancel button standard in the Create New File / Folder TV dialogs) — never static dark/black or low-contrast greyish text on a near-transparent dark background.

## Non-Functional Requirements
- **NFR-01 (Responsiveness & UI Smoothness):** Frequent progress updates from multiple concurrent tasks must be throttled appropriately so scrolling, button presses, and D-pad navigation remain smooth without UI jank or flickering focus.
- **NFR-02 (No ANRs / Background Safety):** All file, archive, network, download, and Vault work must execute off the main UI thread so the Tasks page and notifications remain responsive even during heavy I/O.
- **NFR-03 (Progress Accuracy):** Displayed percentages, bytes processed, item counts, and ETA must be computed monotonically where measurable and never show misleading values (e.g., negative ETA, percentages >100%, or frozen percentages without an indeterminate indicator).
- **NFR-04 (Security & Privacy):** Task labels, notifications, and error messages for Vault operations must not expose sensitive plaintext contents, passphrases, or encryption keys.
- **NFR-05 (Accessibility):** All task controls, status badges, and notification actions must provide clear content descriptions for screen readers, adequate touch targets on Mobile, and predictable D-pad focus order on Android TV.
- **NFR-06 (Localization):** All new user-facing strings (titles, statuses, buttons, Settings section labels, empty states, conflict prompts, and notifications) must use string resources and support localization cleanly.

## Edge Cases & Error States
- **Multiple simultaneous conflicts:** Two or more concurrent tasks hit conflicts at the same time — each task independently enters `Waiting for Conflict`, surfaces in the Needs Attention group, and resolves independently without overwriting the other's choice.
- **Task paused while already cancelling / cancelled while paused:** State transitions must remain valid and never hang in `Pausing...` or restart a cancelled task.
- **Retry on partially completed failed task:** Retrying a failed task must report clearly what is being re-attempted and avoid silently corrupting or deleting already-succeeded items.
- **Source missing or storage disconnected mid-task:** If a source file, SD card, USB drive, or network share disappears mid-operation, the task must fail gracefully with a clear reason and remain available for inspection or Retry (once reconnected).
- **Insufficient storage space:** Operations that run out of destination space must stop cleanly with a clear low-space error message rather than hanging or leaving silent corruption.
- **Unknown total size or dynamic count:** Network streams, certain archives, or folder enumerations still in progress must show an indeterminate progress bar and processed count/bytes rather than `0%` stuck indefinitely.
- **Rapid task completion:** Very fast tasks that finish almost immediately must not leave orphaned notifications, stuck "Active" counts, or jarring error flashes.
- **App/service killed by OS:** When the OS terminates the app process unexpectedly, the spec does not require resuming mid-operation tasks after restart (see Out of Scope), and reopening the app must start with a clean state rather than phantom "Running" tasks.

## Out of Scope
- Persisting task history or resuming interrupted/paused tasks across full app process restarts or device reboots.
- Scheduling/delaying future background tasks (separate from existing download scheduling).
- Reordering task priority queues via drag-and-drop.
- Changing underlying protocol/encryption algorithms or transfer engines beyond what is needed to report progress, pause/resume/cancel, and surface conflicts.
- Bandwidth throttling / speed limit sliders per task.

## Success Criteria
- [ ] All listed operation types (Copy, Move, Extract, Compress, Delete, Network/Cloud/FTP/SMB transfers, HTTP/file downloads, Vault encrypt/decrypt) appear in the unified Background Tasks view page.
- [ ] Users can open the Background Tasks view page both by tapping a persistent progress notification and from the new dedicated Background Tasks section in Settings.
- [ ] Multiple concurrent tasks run independently and can each be paused, resumed, and cancelled without interfering with one another.
- [ ] Bulk actions (Pause All, Resume All, Cancel All, Clear History) work accurately and only affect tasks in the appropriate states.
- [ ] Hitting a file conflict pauses only the affected task in `Waiting for Conflict`, exposes Overwrite / Skip / Rename (Keep Both) + Apply to All, and resumes automatically once resolved while other tasks keep running.
- [ ] Persistent progress notifications stay visible for active/paused/conflict tasks, expose Pause/Resume and Cancel quick actions, and update cleanly on completion, failure, or cancellation.
- [ ] Completed, failed, and cancelled tasks remain visible for the current session with working Retry (for failed tasks) and Clear History controls.
- [ ] When notification permission is denied, tasks still execute and remain fully controllable from the Background Tasks view page via Settings.
- [ ] Android TV UI (Background Tasks page, new Settings section, and conflict/confirmation dialogs) meets all Focused, Selected/Checked (Unfocused), and Unfocused button readability standards (respecting Colorblind Palette) and supports full D-pad navigation without lost focus.
- [ ] Both Mobile and Android TV function across all three store flavours (Google Play, Amazon, FOSS) and all three browser modes (Standalone, Tabbed, Twin Window).
