# Specification: Graceful BitTorrent Engine Degradation & Settings Activity Resolution Safety

## Overview
Two crash reports were captured in `error.txt`:
1. **BitTorrent Native Library Crash on Android 8.0–8.1 (Live):** Opening the Download Manager on an Android 8.0 (API 26) device immediately crashes with a native linkage error because the BitTorrent native library requires a system symbol introduced in Android 9 (API 28). Because the BitTorrent engine is initialized eagerly when the Download Manager opens, users on Android 8.0–8.1 (or any device where the native BitTorrent library fails to load) cannot use HTTP/HTTPS or Batch downloads either.
2. **Missing Settings Activity in FOSS Flavour (Historical + Preventive Audit):** A `2.3.5-FOSS` report recorded an `ActivityNotFoundException` when tapping an AI Settings entry in Settings. That specific entry no longer exists in the current codebase, so this specification covers a preventive verification and safety net ensuring every Settings screen entry resolves cleanly across all store flavours (Google Play, Amazon, and FOSS) and never crashes if a target activity is unavailable.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, and FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (Download Manager, Remote Download Manager, external `.torrent`/`magnet:` entry points, and Settings)

## User Stories
- As a user on Android 8.0 or 8.1 (or a device whose architecture/OS cannot load the BitTorrent native engine), I want to open the Download Manager and use Direct HTTP/HTTPS and Batch downloads normally without the app crashing.
- As a user on a device where BitTorrent is unavailable, I want the Download Manager to clearly indicate that BitTorrent requires Android 9+ (or is unavailable on my device) and explain this gracefully if I tap the Torrent option or open a `.torrent` file or `magnet:` link.
- As a user on Android 9+ with a compatible device, I want BitTorrent downloads (`.torrent` files, `magnet:` links, selective file inspection, and background transfers) to continue working identically to before with zero regressions.
- As a user on any store flavour (Google Play, Amazon, or FOSS) on Mobile or Android TV, I want every visible Settings item to open its destination cleanly without crashing due to an undeclared or flavour-excluded screen.

## Functional Requirements
- **FR-01 — Crash-Free Download Manager Startup:** Opening the Download Manager on Android 8.0–8.1 (API 26–27) or any device where the native BitTorrent engine cannot be loaded MUST NOT crash. Direct HTTP/HTTPS downloads, Batch downloads, download queue controls, filtering, search, speed limits, scheduling, HTTP download interception, and download settings MUST remain fully functional.
- **FR-02 — Safe BitTorrent Availability Detection:** The app MUST determine whether the BitTorrent engine is supported and loadable on the current device without allowing native linkage or load failures to crash the process. Once determined unavailable for the current app session, the app MUST avoid repeatedly attempting to load the failing native engine.
- **FR-03 — Download Manager Torrent Card Unavailable State (Mobile & Android TV):** When BitTorrent is unavailable on the device, the Torrent Downloads card in the Download Manager MUST remain visible with a clear visual unavailable state and an informative indicator (e.g., indicating that Android 9+ is required or BitTorrent is unavailable on this device).
- **FR-04 — Graceful Handling on Direct Torrent Interaction:** When BitTorrent is unavailable and the user taps the Torrent Downloads card, opens a `.torrent` file, launches a `magnet:` link, or triggers a BitTorrent action (including via file browsing, external intents, or Remote Download Manager inspection), the app MUST NOT crash and MUST display a clear, user-friendly message explaining that BitTorrent downloads require Android 9 (API 28) or higher (or are not supported on this device).
- **FR-05 — Safe Restoration & Management of Persisted Torrent Transfers:** If persisted BitTorrent transfer records exist (for example, after restoring a backup or migrating data onto an unsupported device), opening the Download Manager, pausing, resuming, retrying, or removing transfers MUST NOT crash; attempting to start or resume a BitTorrent transfer when the engine is unavailable MUST surface a clear error state on that transfer or notify the user gracefully.
- **FR-06 — Background Services & Remote Download Manager Resilience:** Background download services, download queue restoration, and Remote Download Manager screens MUST operate safely when the local BitTorrent native engine is unavailable (HTTP/HTTPS downloads and remote TV download status monitoring MUST continue to work without crashing).
- **FR-07 — Android TV Focus & Readability Compliance:** On Android TV, the Torrent Downloads card in its unavailable state and any unavailable-notice dialog/controls MUST strictly adhere to the Android TV Focus & Button Readability Standard:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
  - **Selected / Checked State (Unfocused):** Any selectable or toggleable TV control MUST visibly highlight its active selection even when unfocused using an accent-tinted surface and 2dp bright accent border with crisp white text (respecting Colorblind Palette).
  - **Unfocused State:** Every unfocused TV card, button, and interactive control MUST remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons — never unreadable dark/grey text on near-transparent dark glass.
- **FR-08 — Localized User-Facing Strings:** All new user-facing indicators, titles, and messages MUST use translatable string resources (no hardcoded English strings) and have translations synchronized across supported locales.
- **FR-09 — Settings Activity Resolution Audit & Safety Guard Across Flavours:** Every activity launched from Settings across all store flavours (Google Play, Amazon, and FOSS) and both form factors (Mobile and Android TV) MUST be verified to exist and be properly declared in the merged manifest for that flavour, and Settings launches MUST be safeguarded so an unresolvable or missing activity cannot crash the app with `ActivityNotFoundException` (failing gracefully with user feedback instead).

## Non-Functional Requirements
- **NFR-01 — Zero Regression on Supported Devices:** On Android 9+ (API 28+) devices where the BitTorrent native engine loads normally, BitTorrent functionality (adding `.torrent` files, parsing `magnet:` links, selective file tree inspection, speed limiting, zero-seeding enforcement, and background transfer progress) MUST work identically to before.
- **NFR-02 — Main Thread Responsiveness:** Availability checks and graceful fallback handling MUST NOT block the main thread or introduce ANRs during Download Manager startup or Settings navigation.
- **NFR-03 — Flavour Parity & Build Integrity:** All store flavours (Google Play, Amazon, FOSS) and form factors (Mobile, Android TV) MUST build cleanly with no missing manifest declarations or broken references.
- **NFR-04 — Testability:** Core availability-gating behavior and Settings activity resolution safety MUST be covered by automated unit tests.

## Edge Cases & Error States
- **Android 8.0 / 8.1 (API 26–27) Devices:** Native BitTorrent library fails to link due to missing `aligned_alloc`; Download Manager opens cleanly, HTTP/Batch downloads work, and Torrent features show the Android 9+ unavailable notice.
- **Android 9+ Device with Missing/Corrupted/Unsupported ABI Native Library:** Even on API 28+, if the native BitTorrent library fails to load (e.g., stripped split APK or unsupported CPU ABI), the app catches the linkage/load failure cleanly and falls back to the same unavailable state instead of crashing.
- **External `.torrent` File or `magnet:` Intent on Unsupported Device:** Launching the app via an external `magnet:` URI or `.torrent` file from a browser or file manager shows the user-friendly unavailable message without crashing or leaving a blank screen.
- **Backup Restore / Existing Queue with Torrent Items on Unsupported Device:** Existing torrent entries in the download database do not crash queue hydration or "Resume All" / "Retry Failed"; HTTP items still resume and download normally while torrent items report the unavailable reason.
- **Remote Download Manager on Unsupported Mobile Device Controlling Supported TV:** Viewing remote TV downloads on an Android 8.0–8.1 phone MUST NOT crash; any local `.torrent` metadata parsing on the phone degrades gracefully if the local native engine is unavailable.
- **FOSS vs. Google/Amazon Flavour Differences in Settings:** Features excluded or stubbed in FOSS (or TV-only/Mobile-only screens) MUST either be hidden where not applicable or resolve to a declared activity; no visible Settings row may throw `ActivityNotFoundException`.
- **Android TV D-Pad Navigation:** Users navigating the Download Manager with a D-pad can still focus the Torrent card in its unavailable state (seeing clear yellow focus with dark text and crisp unfocused readability) and press Select/OK to read the unavailable explanation.

## Out of Scope
- Rebuilding or replacing the BitTorrent native library to run on Android 8.0–8.1 (API 26–27).
- Raising the app's minimum supported Android version (`minSdk`) above Android 8.0 (API 26).
- Re-introducing or restoring the removed `AiSettingsActivity` feature.
- Redesigning the Download Manager UI beyond adding the unavailable indicator/message for BitTorrent.

## Success Criteria
- [ ] Opening the Download Manager on an Android 8.0–8.1 (API 26–27) device or when the BitTorrent native engine fails to load succeeds without throwing `LinkageError` or `UnsatisfiedLinkError`.
- [ ] Direct HTTP/HTTPS downloads, Batch downloads, speed limits, filters, and scheduling work end-to-end when BitTorrent is unavailable.
- [ ] When BitTorrent is unavailable, the Torrent Downloads card displays a clear unavailable / Android 9+ indicator on both Mobile and Android TV, and tapping it or opening a `.torrent` file / `magnet:` link shows a clear user-friendly explanation without crashing.
- [ ] On Android TV, the unavailable Torrent Downloads card and any notice dialog meet the Focused (yellow highlight + dark text/icons, Colorblind Palette aware), Selected/Checked, and Unfocused (frosted glass + bright white text/icons) readability standards.
- [ ] On Android 9+ devices with a working native library, all existing BitTorrent workflows (`.torrent` files, `magnet:` links, selective download inspector, background downloads) continue to work with zero regressions.
- [ ] Every activity launched from Settings is verified to resolve across Mobile & TV and Google, Amazon, and FOSS flavours, with a safety guard preventing `ActivityNotFoundException` crashes.
- [ ] All new strings are localized and verified, and automated unit tests cover the BitTorrent availability/fallback behavior and Settings resolution safety.
