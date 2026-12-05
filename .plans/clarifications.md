# Clarifications: Network Read-Only Handling, Unified Twin Window Clipboard & NFS Navigation Fixes

## Status
Answers received — ready to update `spec.md` (FR-18 and refinements) and proceed to `/plan` (then `/tasks`).

## Questions and Answers

### Read-Only Connections & UI Behavior

**Q1.** When a pane is viewing a Read-Only connection (or read-only folder) and the clipboard is non-empty, how should the Paste FAB behave?
**A:** Keep the Paste FAB visible (styled as read-only/disabled); tapping it opens the dedicated Read-Only dialog.

**Q2.** What actions should the dedicated Read-Only dialog offer?
**A:** Informational message explaining the Read-Only state + an **"Edit Connection"** shortcut button (when read-only is due to the UFM connection setting) alongside **OK / Close**.

**Q3.** Should Online Storage (OneDrive, Google Drive, Dropbox, S3, WebDAV, RClone) also get a new user-configurable Read-Only toggle?
**A:** Keep the Read-Only toggle on `NetworkShareEditActivity` (covering SMB, FTP, SFTP, SCP, NFS, WebDAV, DLNA); Online Storage relies on server permission errors (handled honestly by Issue 1).

### Clipboard Semantics (Single-Pane vs. Twin Window)

**Q4.** How should Copy behave with UFM's existing multi-slot clipboard?
**A:** Preserve UFM's existing multi-slot clipboard (up to 10 slots) across Standalone, Tabbed, and Twin Window, retiring the duplicate legacy `NetworkClipboard` so counts are never doubled and reusing the existing slot picker (per-slot delete + Clear All) in Twin Window.

### Transfer Verification & Error Reporting

**Q5.** How should partial or full transfer failure details be presented?
**A:** Show a `UFMStandard` summary/error dialog immediately stating succeeded/failed/skipped counts and listing up to 15 failed items with their error reasons (plus `"...and N more"` if larger), ensuring full D-pad friendliness on Android TV.

**Q6.** Which remote backends should run the post-write existence + size verification check?
**A:** SMB and NFS only (where silent write failures were reported, avoiding extra latency and eventual-consistency issues on Cloud/S3 APIs).

## Spec / Plan Impact
- **FR-18 (`spec.md` — meaningful change):** Currently states *"Starting a new Copy operation MUST replace the existing clipboard contents by default."* Based on **Q4**, this should be updated to: *"Preserve UFM's existing multi-slot clipboard (up to 10 slots) across Standalone, Tabbed, and Twin Window, deduplicating items and retiring any separate duplicate clipboard store."*
- **FR-03 (`spec.md` — refinement):** Scope post-write existence + size verification to SMB and NFS backends (**Q6**).
- **FR-04 (`spec.md` — refinement):** Specify immediate `UFMStandard` summary/error dialog listing up to 15 failed items + reasons (**Q5**).
- **FR-07 / FR-08 (`spec.md` — refinement):** Clarify that Paste FAB remains visible in read-only/disabled styling and opens the dedicated Read-Only dialog with **OK / Close** + **Edit Connection** shortcut for UFM read-only network shares (**Q1, Q2**), and that connection-level Read-Only configuration remains on network share setup while Online Storage relies on server permission errors (**Q3**).
- **`plan.md`:** Not yet created for this feature — will incorporate all confirmed clarifications when `/plan` runs.

## Confirmed — Next Steps
All 6 clarification questions have been answered. Once `spec.md` is updated with the Q4 (FR-18) change and refinements above, run `/plan` to design the implementation architecture, followed by `/tasks`.
