# Specification: IDM-Level Download Manager

## Overview
Upgrade Ultimate File Manager Pro's built-in HTTP/HTTPS Download Manager into a desktop-class, IDM-level download engine and queue manager while remaining 100% compliant with Google Play, Amazon Appstore, and FOSS/F-Droid policies. This upgrade introduces multi-segment parallel downloading with dynamic chunk splitting, full queue/concurrency and time-window scheduling, global and per-download bandwidth throttling, advanced link/authentication and batch-capture tools, automatic file categorization, checksum verification, and crash/reboot-resilient persistence — while sharing unified queue, scheduling, and speed-limit controls cleanly alongside existing Torrent downloads.

## Platform & Flavour Scope
- **Platforms:** Both Mobile (Phone/Tablet) and Android TV
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid) — strictly compliant with all store policies
- **Browser Modes (if applicable):** N/A for the Download Manager screen itself; entry points from the Main Menu, Smart Link Router, Share intent, and opt-in Clipboard capture remain consistent across the app

## User Stories
- As a power user downloading large files, I want the Download Manager to split HTTP/HTTPS downloads into multiple parallel connections with dynamic chunk splitting so that I achieve maximum throughput and can visually track per-segment progress.
- As a user managing multiple downloads, I want configurable concurrency limits, queue priority/reordering, pause/resume all, auto-retry, and a time-window scheduler (with Wi-Fi and charging rules) so that downloads run unattended when it suits my network and battery.
- As a user on a shared or metered connection, I want global and per-download speed limits plus live speed/segment telemetry so that large downloads do not saturate my internet connection.
- As a user downloading from authenticated or expiring links, I want to refresh an expired download URL without losing already-downloaded progress, configure custom HTTP headers/cookies/User-Agent/Referer/Basic Auth, import batch URL lists (including numbered sequences), and optionally capture copied download links from the clipboard.
- As an organized user, I want completed downloads automatically sorted into category folders by file type, predictable duplicate filename handling, built-in MD5/SHA-256 checksum verification, and automatic recovery if the app or device restarts mid-download.
- As an Android TV user, I want to configure, monitor, prioritize, and control all Download Manager features comfortably using only a D-pad remote with crisp, readable, colorblind-safe focus and selection states.

## Functional Requirements

### 1. Multi-Segment Parallel HTTP/HTTPS Downloading
- **FR-01:** The Download Manager MUST probe the remote server before starting a transfer to determine file size, filename (honoring `Content-Disposition` with safe filename sanitization before falling back to URL path), `Accept-Ranges` support, and cache validators (`ETag` / `Last-Modified`).
- **FR-02:** When the server supports byte-range requests and the file meets a minimum size threshold, the Download Manager MUST split the download into multiple parallel segments (user-configurable default and per-download override, e.g., 1 to 16 connections).
- **FR-03:** The engine MUST support **dynamic re-segmentation (work-stealing)**: when a segment finishes while other active segments still have a large remaining byte range, the idle connection splits the largest remaining active segment in half so all connections stay utilized until completion.
- **FR-04:** When a server does not support byte ranges, returns an unknown content length, or rejects partial-content requests, the Download Manager MUST automatically and transparently fall back to single-stream downloading without failing the transfer.
- **FR-05:** On resume of a paused or interrupted transfer, the Download Manager MUST validate `ETag` / `Last-Modified` (when provided by the server). If the remote file has changed since the transfer started, the user MUST be warned and offered a clean restart from zero rather than silently producing a corrupted file.
- **FR-06:** Each active HTTP/HTTPS download MUST display per-segment progress visualization (a segmented progress bar showing each chunk's completion state) alongside overall progress percentage, downloaded/total size, active connection count, current speed, and ETA.
- **FR-07:** Disk space preflight validation MUST run before allocating or writing a download and warn/block cleanly when insufficient storage is available.

### 2. Queue Management, Concurrency & Scheduling
- **FR-08:** Users MUST be able to configure the maximum number of simultaneous active downloads (e.g., 1 to 5, with excess downloads placed in a `Queued` state and started automatically as slots open).
- **FR-09:** Users MUST be able to change download queue order (move to top/bottom or reorder) and assign priority levels (High, Normal, Low) so higher-priority queued items start first.
- **FR-10:** Users MUST have global **Pause All**, **Resume All**, and **Retry Failed** controls, as well as per-item Pause, Resume, Retry, Cancel, and Delete (with an option to delete the partial/downloaded file from storage or remove from list only).
- **FR-11:** Failed downloads caused by transient network errors or timeouts MUST support configurable **auto-retry** (retry count and exponential/fixed backoff delay) before transitioning to a permanent `Failed` state.
- **FR-12:** The Download Manager MUST include a **Scheduler** allowing users to define a start time, an optional stop time (time window), and recurrence (once, daily, or selected days of the week) for queued or scheduled downloads.
- **FR-13:** Users MUST be able to configure execution constraints that pause and automatically resume downloads when conditions change:
  - Network policy: Wi-Fi only vs. All networks (preserving existing preference).
  - Power policy: Only while charging (optional) and pause below a configurable low-battery threshold (optional).
  - Roaming guard: Pause on metered/roaming mobile connections (optional).
- **FR-14:** Where applicable (global queue concurrency, Pause All / Resume All, Scheduler start/stop windows, and global speed-limit controls), the unified Download Manager UI MUST coordinate cleanly with existing Torrent downloads without altering core Torrent protocol behavior.

### 3. Speed Limiter & Bandwidth Telemetry
- **FR-15:** Users MUST be able to set a **global download speed limit** (in KB/s or MB/s, or Unlimited) that dynamically caps aggregate download throughput across active downloads, with a quick toggle directly accessible from the Download Manager screen.
- **FR-16:** Users MUST be able to set an optional **per-download speed limit** that overrides or further restricts an individual download.
- **FR-17:** Speed limit changes MUST take effect immediately on currently running downloads without requiring a pause/restart.
- **FR-18:** Users MUST be able to open a **Download Details** view for any item showing live speed, average speed, elapsed time, ETA, server range-support status, per-segment status/progress, final destination path, and error history (if any).

### 4. Link, Authentication & Batch Capture Power Tools
- **FR-19:** Users MUST be able to **Refresh / Update Download URL** on any paused or failed HTTP/HTTPS download (for example, when a signed/expiring download link returns HTTP 401/403/410) and resume from the exact existing downloaded bytes without losing progress, provided the new link serves the same file (verified via size / validator check with explicit user override warning if mismatched).
- **FR-20:** When adding or editing an HTTP/HTTPS download, users MUST be able to expand an **Advanced Options** section to configure:
  - Custom filename and custom destination folder (using the app's standard Folder Picker).
  - Custom HTTP headers (key/value pairs), `Referer`, `Cookie`, and `User-Agent` (including presets such as Default, Mobile Browser, Desktop Browser, or Custom).
  - HTTP Basic Authentication (username and password).
  - Segment count override and per-download speed limit.
  - Scheduled start toggle (add to queue/schedule without starting immediately).
- **FR-21:** Users MUST be able to add **Batch Downloads** via:
  - Pasting multiple URLs (one per line) into a batch dialog.
  - Importing a plain-text (`.txt`) file containing one URL per line.
  - Defining a wildcard/sequence pattern (e.g., `https://example.com/archive_[01-10].zip` with start, end, step, and zero-padding preview before confirming).
- **FR-22:** Users MUST be able to enable an **opt-in Clipboard URL Capture** setting (disabled by default): when enabled and the user opens the Download Manager or taps "Add Download", a valid HTTP/HTTPS URL currently on the clipboard is pre-filled or offered with a one-tap prompt.
- **FR-23:** Existing **Smart Link Router** (HTTP/HTTPS interception), **Share intent**, and **Legal & Non-Piracy Gate** flows MUST remain intact and route into the upgraded Add Download / preflight flow.

### 5. Auto-Categorization, Duplicate Handling, Integrity & Persistence
- **FR-24:** Users MUST be able to enable **Auto-Categorization** (with configurable extension-to-subfolder rules) that automatically routes downloads into category folders under the configured download directory (e.g., `Compressed`, `Documents`, `Music`, `Programs / APKs`, `Videos`, `Images`, `Other`), while still allowing per-download folder override.
- **FR-25:** Users MUST be able to configure **Duplicate Filename Handling**:
  - Auto-rename (`file (1).ext`, `file (2).ext`) — default.
  - Overwrite existing file.
  - Skip / Ask user before starting.
- **FR-26:** Users MUST be able to provide an expected **MD5 or SHA-256 checksum** (when adding a download or after completion) and trigger **Checksum Verification** on any completed download, displaying a clear Match / Mismatch result and allowing copying of the computed hash.
- **FR-27:** Users MUST be able to filter and search the Download Manager list by status (`All`, `Active`, `Queued`, `Paused`, `Completed`, `Failed`) and by category (`Videos`, `Music`, `Documents`, `Archives`, `APKs`, `Other`), and open or reveal completed files directly in UFM's file browser.
- **FR-28:** All download records, queue order, priorities, schedules, per-segment byte offsets, custom headers/URLs, and settings MUST be **persisted across app termination and device reboot**. On restart, previously interrupted downloads MUST cleanly transition to `Paused` (or auto-resume if the user enables "Auto-resume on launch/boot") with zero progress loss.
- **FR-29:** All new Download Manager preferences MUST be included in UFM's **Settings Backup & Restore** system (excluding sensitive credentials such as Basic Auth passwords or Cookie values, which MUST NOT be exported in plaintext backups).

### 6. Android TV Focus, Selection & Unfocused Readability Standard
- **FR-30:** Every interactive Download Manager screen, dialog, toolbar, filter chip, queue item, settings row, and action button on Android TV MUST be 100% navigable via D-pad without requiring touch input.
- **FR-31:** **Focused State (TV):** Every focusable item MUST display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused.
- **FR-32:** **Selected / Checked State (TV, Unfocused):** Every selectable, checkable, or toggleable TV control (filter chips, priority selectors, category toggles, schedule day pills, mode buttons) MUST visibly highlight its active selection when unfocused using an accent-tinted surface + 2dp bright accent border with crisp white text (respecting Colorblind Palette) so the user can simultaneously tell which option is selected and where D-pad focus is.
- **FR-33:** **Unfocused State (TV Buttons & Controls):** Every unfocused TV button and interactive control MUST remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons — never static dark/black or low-contrast greyish text on a dark background.

### 7. Store Policy Compliance & Privacy
- **FR-34:** The Download Manager MUST remain strictly compliant with Google Play, Amazon Appstore, and FOSS/F-Droid policies: it MUST operate strictly as a general-purpose user-initiated file download manager for direct HTTP/HTTPS URLs, MUST enforce the existing Legal & Non-Piracy Gate on first use, and MUST NOT bundle media-platform downloaders, DRM bypass tools, or streaming-site scrapers.

## Non-Functional Requirements
- **NFR-01 (Performance & Throughput):** Multi-segment downloads MUST achieve measurably higher throughput than single-stream downloads on range-capable servers without causing UI jank, ANRs, or excessive memory usage (bounded stream buffers per segment).
- **NFR-02 (Storage Safety & Security):** All resolved filenames MUST be sanitized against path traversal (`..`, path separators, illegal filesystem characters) and verified to stay within the approved destination directory. Temporary/partial files MUST be safely isolated (e.g., via a partial file suffix or atomic rename on completion) so incomplete downloads are never mistaken for finished files by media scanners or external apps.
- **NFR-03 (Credential Security):** Per-download Basic Auth credentials and custom `Cookie` / `Authorization` headers MUST be protected at rest, masked in UI displays and logs, never written to plaintext logs/crash reports, and excluded from plaintext settings exports.
- **NFR-04 (Battery & Background Reliability):** Active downloads MUST run reliably in a foreground service with accurate, throttled notification progress updates (no notification spam) and clean Pause/Cancel notification actions. Scheduled downloads MUST wake reliably without draining battery via busy-waiting.
- **NFR-05 (Accessibility & Localization):** All new user-facing strings MUST be defined in translatable string resources (no hardcoded English in code), support RTL layouts, and maintain readable contrast across Light, Dark, TV, and Colorblind Palette themes.
- **NFR-06 (App Size & Optimization):** Any new functionality MUST preserve release R8 optimization, obfuscation, and shrinking scores (>80%) and avoid unnecessary binary bloat.

## Edge Cases & Error States
- **Server ignores `Range` header (returns HTTP 200 instead of 206):** Gracefully fall back to single-segment streaming from byte 0 and update UI to indicate non-resumable / single-connection mode.
- **Server returns HTTP 416 (Range Not Satisfiable) or `ETag`/`Last-Modified` mismatch on resume:** Halt segment writes, notify the user that the remote file changed, and offer a one-tap restart from byte 0.
- **Expired signed URL (HTTP 401/403/410) mid-download:** Pause transfer without deleting partial data and prominently offer the **Refresh URL** action.
- **Network loss / Wi-Fi drop / battery low / charging unplugged mid-transfer:** Flush segment progress to disk, pause cleanly with a clear status reason (e.g., "Waiting for Wi-Fi", "Waiting for charger"), and auto-resume when conditions are met.
- **Storage full mid-download:** Immediately pause all segments of the affected download, preserve already-written bytes, and display a clear "Insufficient storage space" error with retry once space is freed.
- **Redirect chains & cross-host redirects:** Follow standard HTTP 301/302/303/307/308 redirects (up to a safe limit) while stripping sensitive `Authorization`/`Cookie` headers on cross-origin redirects; fail cleanly on redirect loops.
- **Unknown Content-Length (chunked transfer encoding):** Disable multi-segment splitting, stream as a single connection, show downloaded bytes and live speed with indeterminate progress bar.
- **Duplicate URL or duplicate filename:** Detect duplicate active/queued URLs (warn user) and apply the configured duplicate filename policy (auto-rename, overwrite, or ask).
- **App killed by OS or device rebooted mid-download:** Restore all queue entries and exact per-segment progress on next launch without corrupting partial files.
- **Invalid or empty Batch URL import / malformed wildcard sequence:** Show per-line validation summary (valid vs. skipped lines) before enqueueing so valid links can still proceed.
- **Target folder deleted or became read-only (e.g., unmounted SD card/USB):** Pause transfer with a clear "Destination unavailable" error and allow the user to pick a new destination folder.

## Out of Scope
- Built-in web browser, in-app webview link sniffer, or automated video/audio stream grabber (e.g., YouTube, social media, or DRM-protected streaming sites) — explicitly excluded to guarantee Google Play and Amazon Appstore compliance.
- HLS (`.m3u8`) / DASH (`.mpd`) encrypted or DRM media stream ripping.
- MPV-level video player enhancements and SD Maid-level cleaner features (will be specified separately).
- Rewriting or overhauling the internal Torrent protocol engine (only unified queue/scheduler/speed-limit UI coordination is in scope).
- Browser extensions for desktop/third-party mobile browsers beyond Android's standard Share intent and existing Smart Link Router.
- Automatic post-download archive extraction or script execution (may be considered in a future spec).

## Success Criteria
- [ ] A range-capable HTTP/HTTPS file splits into the configured number of parallel segments, dynamically splits remaining chunks when a segment finishes early, and completes with byte-for-byte identical output (verified by SHA-256).
- [ ] A non-range / unknown-length HTTP/HTTPS download automatically falls back to single-stream mode and completes cleanly without error.
- [ ] Pausing a multi-segment download, force-closing the app (or rebooting the device), and resuming completes the file intact with zero progress loss.
- [ ] Refreshing an expired URL on a partially downloaded file resumes from the existing byte offset and completes with a valid checksum.
- [ ] Queue concurrency cap strictly limits active downloads to the configured maximum and automatically starts queued items in priority/order as active items finish or pause.
- [ ] Global and per-download speed limits accurately throttle download throughput in real time without restarting the transfer.
- [ ] Scheduled downloads start and stop automatically according to the configured time window and respect Wi-Fi, charging, and low-battery constraints.
- [ ] Batch URL import (multi-line paste, `.txt` file, and `[01-10]` sequence pattern) previews and enqueues all valid URLs accurately.
- [ ] Custom HTTP headers, User-Agent, Referer, Cookies, and Basic Auth are sent accurately on initial and resumed segment requests, and credentials are never leaked in logs or plaintext backups.
- [ ] Auto-categorization routes downloaded files into the configured category subfolders, duplicate filenames follow the user's selected policy, and MD5/SHA-256 verification accurately reports matches and mismatches.
- [ ] All Download Manager screens, dialogs, filters, and settings on Android TV are fully D-pad navigable and comply with the Focused (yellow highlight + dark text/icons), Selected/Checked (accent surface + 2dp accent border + white text), and Unfocused (frosted glass + visible border + white text/icons) standards, including Colorblind Palette support.
- [ ] All new preferences appear in Settings Backup & Restore (with sensitive auth headers/passwords excluded) and all new strings are localized without hardcoded English.
- [ ] Zero Google Play / Amazon Appstore policy violations (no restricted media grabbers, Legal Gate preserved).
