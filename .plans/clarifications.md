# Clarifications: User-Reported Fixes & Player Enhancements (v2.3.1 Feedback)

## Status
Answers received — ready for /tasks

## Questions and Answers

### Scope & Platforms
**Q1.** Should all 5 issues raised in `error.txt` be covered in a single specification?
**A:** Include all 5 issues in one spec.

**Q2.** Which platforms and store flavours should this specification target?
**A:** Both Mobile and Android TV, all store flavours (Google Play, Amazon, FOSS / F-Droid).

**Q3.** Which features should trigger the Local Network Access permission check and onboarding prompt?
**A:** All local-network features (SMB, NFS, FTP, SFTP, WebDAV, Wireless ADB, LAN tools) when permission is missing on supported Android versions.

**Q4.** In "Save to…", how should duplicate filenames in the destination folder be handled?
**A:** Auto-rename with counter (e.g. `file (1).ext`) by default.

### Local Network Access & Onboarding
**Q5.** In the "Grant Permissions" onboarding screen, should Local Network Access be optional or required to proceed? Also, does it show for all Android versions or only where required?
**A:** Optional — allow continuing onboarding without granting it (so offline/local-only users are not blocked; if they later use a local-network feature, the "Allow Local Network Access" dialog prompts them). Unlike Notifications (which is currently required on API 33+), Local Network Access is optional in onboarding, and **only appears on Android 17+ (API 37+)** where `ACCESS_LOCAL_NETWORK` is enforced (`LocalNetworkPermissionManager.isEnforced()`).

**Q6.** For WebDAV (which can be either a local LAN server or a public internet URL), when should Local Network Access be checked?
**A:** Check for all local/LAN hosts (private IPs, `.local`, `localhost`) AND prompt on WebDAV/network timeout when permission is missing; always check for SMB, NFS, and Wireless ADB.

### Internal Player (mpv Pro) — External Subtitles & Audio
**Q7.** How should users pick external subtitle and external audio files (including from network servers) in the Internal Player?
**A:** Use UFM's built-in file picker (supporting Local + saved Network/Cloud storages) for both external subtitles and external audio, with an option to use the system picker.

**Q8.** When an external audio or subtitle file is loaded in mpv Pro, should it auto-select immediately and should it persist across sessions?
**A:** Automatically switch to the newly loaded external audio/subtitle track immediately, and keep it for the current playback session only.

### Twin Window Navigation
**Q9.** In Twin Window mode, when a pane is already at a storage root (e.g. Internal Storage) and the user taps that pane's top-left Back/Up arrow, what should happen?
**A:** Navigate that pane to an in-pane Storage & Network Root Picker (Local, SD, saved SMB/NFS/FTP/WebDAV), never closing Twin Window from a pane's top-left arrow.

## Spec / Plan Impact
All answers align with [spec.md](file:///F:/Share/UFM/.plans/spec.md) and refine the concrete behaviors without invalidating any requirements:
- **FR-01 / FR-02:** Confirmed Local Network Access onboarding item is shown only on Android 17+ (API 37+) and is optional to continue onboarding.
- **FR-03 / FR-04:** Confirmed WebDAV checks Local Network Access proactively for local/LAN hosts and prompts on timeout if permission is missing.
- **FR-11 / FR-12 / FR-13:** Confirmed unified UFM built-in file picker (Local + Network/Cloud) with system picker option, immediate auto-selection of loaded external tracks, and session-only scope.
- **FR-18 / FR-19:** Confirmed tapping the top-left Back/Up arrow at a pane's storage root opens an in-pane Storage & Network Root Picker and never closes Twin Window.

## Confirmed — Ready for /tasks
All clarification questions are answered and recorded. No outstanding changes to `spec.md` are required. Ready to proceed with `/plan` or `/tasks`.
