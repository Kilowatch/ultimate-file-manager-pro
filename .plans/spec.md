# Specification: Download Manager Resume Recovery & Force Recheck (Issue #105)

## Overview
When Android terminates or stops the Download Manager due to insufficient RAM (or any unexpected process death / automatic stop), previously active downloads must accurately display their already-downloaded progress upon reopening the Download Manager and cleanly resume when the user taps **Resume**. Additionally, a **Force Recheck** action must be provided for both BitTorrent/Magnet and Direct HTTP/HTTPS downloads so users can verify on-disk downloaded data, update progress accurately, and automatically resume downloading any missing or corrupted portions.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (Download Manager)

## User Stories
- As a user whose download was automatically stopped by Android due to low RAM, I want the Download Manager to display my real downloaded progress when I reopen it so that I know my progress was not lost.
- As a user with a stopped, paused, or errored download, I want tapping **Resume** to reliably continue downloading from where it left off so that I do not have to restart large files from scratch.
- As a user recovering from an unexpected stop or suspected partial-file corruption, I want to trigger **Force Recheck** from either a download item's action menu or its Transfer Details dialog so that the app verifies what is validly on disk, corrects the displayed progress, and automatically resumes downloading any missing or corrupted parts.
- As an Android TV user navigating with a D-pad, I want the Resume and Force Recheck actions and checking status indicators to be clearly readable and focusable in both focused and unfocused states.

## Functional Requirements

### Progress Persistence & Recovery After Automatic Stop
- **FR-01:** Download progress (downloaded bytes, total size when known, and transfer state) for both Direct HTTP/HTTPS and BitTorrent/Magnet transfers MUST be persisted periodically during active downloading so that an unexpected OS kill or low-RAM stop does not reset progress to 0%.
- **FR-02:** When the user reopens the Download Manager after an automatic stop or process termination, any transfer that was previously active or stopped MUST appear with its accurately persisted downloaded progress (percentage, downloaded bytes / total bytes) rather than 0% or stale/blank progress.
- **FR-03:** Transfers interrupted by an unexpected stop or process kill MUST be restored in a clearly indicated stopped/paused state (rather than stuck in an active "Downloading" state with zero speed) so the user immediately sees that the download is stopped and can resume it.

### Reliable Resume Behavior
- **FR-04:** Tapping **Resume** on any stopped, paused, or recoverable errored download (both BitTorrent/Magnet and Direct HTTP/HTTPS) MUST reliably re-initialize the transfer as needed and resume downloading from the already-downloaded portion on disk.
- **FR-05:** For BitTorrent/Magnet transfers that were stopped by process death (where no live in-memory session exists), tapping **Resume** MUST re-attach the transfer to its existing target folder and partial files on disk so already-downloaded pieces are preserved rather than restarted from zero.
- **FR-06:** For Direct HTTP/HTTPS transfers that support byte-range requests, tapping **Resume** MUST continue from the verified/persisted downloaded byte positions without re-downloading completed portions.
- **FR-07:** If a resumed Direct HTTP/HTTPS transfer's server no longer supports range requests or the remote file has changed since the last download (e.g., validator mismatch), the download MUST cleanly restart from byte 0 rather than producing a corrupted file, and inform the user if appropriate.
- **FR-08:** On devices or builds where the BitTorrent engine is unavailable, attempting to resume or recheck a BitTorrent/Magnet item MUST surface the existing torrent-unavailable notice cleanly without crashing or getting stuck.

### Force Recheck Action
- **FR-09:** A **Force Recheck** action MUST be available for both BitTorrent/Magnet and Direct HTTP/HTTPS downloads in two places:
  1. The download item's action / overflow menu.
  2. The **Transfer Details** dialog.
- **FR-10:** **Force Recheck** MUST be available for stopped, paused, errored, or incomplete downloads (and may also be invoked on an active download by pausing it first, verifying, and resuming).
- **FR-11:** While a Force Recheck is in progress, the transfer MUST display a clear **"Checking…"** / **"Verifying…"** state and verification progress in the Download Manager UI so the user knows verification is actively running and has not hung.
- **FR-12:** For **BitTorrent/Magnet** downloads, **Force Recheck** MUST verify all downloaded pieces on disk against the torrent metadata hashes, update the transfer's downloaded progress to reflect only valid verified pieces, and:
  - If all pieces are verified complete, mark the download as **Completed**.
  - If any pieces are missing or failed verification, automatically resume downloading the missing/corrupted pieces.
- **FR-13:** For **Direct HTTP/HTTPS** downloads, **Force Recheck** MUST verify the partial file(s) and segment state on disk (checking file existence, actual on-disk byte sizes against recorded progress, and—when a complete file is present and an expected checksum is configured—checksum verification), reconcile any discrepancies (resetting missing/truncated segments or adjusting recorded progress to match valid on-disk data), and:
  - If the file is complete and valid, mark the download as **Completed**.
  - If portions are missing, truncated, or invalid, automatically resume downloading the remaining/missing portions (or restart from 0 if the server does not support range requests).
- **FR-14:** Users MUST be able to cancel or pause an in-progress Force Recheck cleanly without corrupting the transfer record or leaving it stuck in a "Checking" state.

### Android TV UI & Focus Standards
- **FR-15:** All new or updated interactive controls on Android TV (including Force Recheck menu entries, Transfer Details buttons, and download list items) MUST follow the Android TV Focus & Button Readability Standard:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** Any selectable, checkable, or toggleable TV control MUST visibly highlight its active selection even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette).
  - **Unfocused State:** Every unfocused TV button and interactive control MUST remain clearly readable with a visible frosted glass surface/outline and crisp bright white text and icons — never dark/grey text on a near-transparent dark background.

## Non-Functional Requirements
- **NFR-01 (Low-RAM Resilience):** Progress persistence and Force Recheck verification MUST operate with bounded, low memory overhead (streaming/chunked I/O rather than loading large files into RAM) so they do not trigger secondary out-of-memory kills on low-RAM devices (especially Android TV boxes and budget phones).
- **NFR-02 (Responsiveness / No ANR):** Opening the Download Manager, tapping Resume, and running Force Recheck MUST perform all disk I/O, hash/checksum verification, and metadata loading off the main UI thread so the UI stays responsive with zero ANRs.
- **NFR-03 (Data Integrity):** Resuming or rechecking a download MUST never silently overwrite a completed file with corrupted data or leave orphaned/inconsistent progress counts.
- **NFR-04 (Accessibility):** All new buttons, menu items, and status labels (including "Force Recheck" and "Checking…") MUST have clear content descriptions / TalkBack announcements and follow existing localization conventions.

## Edge Cases & Error States
- **Partial file deleted or moved externally:** If the user deleted or moved the partial download file(s) before tapping **Resume** or **Force Recheck**, progress MUST reset to 0% and the download MUST restart cleanly from the beginning (or show a clear error if the target folder is no longer writable/accessible).
- **Target storage unmounted or out of space:** If the destination storage is unavailable or lacks sufficient free space when resuming or after Force Recheck, the transfer MUST transition to a clear error state with an actionable message rather than failing silently.
- **Expired HTTP download link on resume/recheck:** If resuming an HTTP/HTTPS download after a stop or Force Recheck receives an authorization/expiration response (e.g., HTTP 401/403/410), the transfer MUST preserve the already-downloaded partial data on disk and surface the existing expired-link / refresh-URL recovery path.
- **Magnet link stopped before metadata was fetched:** If a Magnet download was stopped before torrent metadata was received (0 bytes, no metadata yet), **Resume** or **Force Recheck** MUST re-fetch metadata and begin downloading without crashing.
- **App killed while Force Recheck is running:** If Android kills the app mid-recheck due to low RAM, reopening the Download Manager MUST restore the transfer to a clean stopped/paused state (never stuck permanently in "Checking…") so the user can Resume or Force Recheck again.
- **Multiple rapid taps on Resume or Force Recheck:** Repeated taps MUST be idempotent and MUST NOT spawn duplicate download tasks or duplicate verification jobs for the same transfer.
- **Completed download:** If Force Recheck is run on a file that is already 100% present and valid on disk, it MUST NOT unnecessarily re-download the file and MUST transition directly to Completed.

## Out of Scope
- Changing the Download Manager's overall visual redesign or adding new download protocols (e.g., FTP/SFTP/NZB).
- Automatic background resume on device reboot without user action (beyond existing scheduler/constraint policies).
- Modifying Android OS low-memory killer (LMK) behavior or requesting special system privileges.
- Remote Download Manager (rclone / external server downloads) — this specification covers the local Download Manager only.

## Success Criteria
- [ ] After simulating an unexpected process death / low-RAM stop during an active BitTorrent/Magnet download, reopening the Download Manager displays the previously downloaded progress (not 0%) and shows the transfer in a stopped/paused state.
- [ ] After simulating an unexpected process death / low-RAM stop during an active Direct HTTP/HTTPS download, reopening the Download Manager displays the previously downloaded progress (not 0%) and shows the transfer in a stopped/paused state.
- [ ] Tapping **Resume** on a stopped BitTorrent/Magnet or Direct HTTP/HTTPS download reliably resumes from the existing on-disk progress without restarting from zero (when supported).
- [ ] **Force Recheck** is accessible from both the download item's action/overflow menu and the Transfer Details dialog on both Mobile and Android TV.
- [ ] Running **Force Recheck** on a BitTorrent/Magnet download displays a Checking/Verifying state, verifies on-disk pieces, updates progress accurately, and automatically resumes downloading missing/corrupted pieces (or marks Completed if 100% valid).
- [ ] Running **Force Recheck** on a Direct HTTP/HTTPS download displays a Checking/Verifying state, verifies on-disk partial/segment data (and expected checksum if complete and configured), updates progress accurately, and automatically resumes missing/invalid portions (or marks Completed if valid).
- [ ] Edge cases (externally deleted partial file, missing storage, expired HTTP link, magnet without metadata, repeated taps, kill during recheck) are handled gracefully with no crashes or stuck states.
- [ ] On Android TV, all affected controls and dialogs meet the Focused (yellow highlight / Colorblind Palette + dark text/icons), Selected/Checked (unfocused accent surface + 2dp border + white text), and Unfocused (frosted glass + bright white text/icons) readability standards.
- [ ] All verification and recovery operations run off the main thread with bounded memory usage and zero ANRs.
