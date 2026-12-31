# Task List: Comprehensive Documentation Overhaul (`README.md` Update + In-Depth `FEATURES.md`)

**References:** `.plans/spec.md`, `.plans/plan.md`, `.plans/clarifications.md`  
**Target Version Baseline:** `2.3.9` (documentation-only; no version bump, no code/resource edits)

---

## Setup
- [x] [T001] [P] Inspect `UFM-Windows/README.md` and `UFM-Linux/README.md` exact line targets so Track A edits are surgical and preserve existing formatting

---

## Feature Implementation

### Track A — Root `README.md` & Companion READMEs
> **Owned files:** `README.md`, `UFM-Windows/README.md`, `UFM-Linux/README.md`

- [x] [T002] [P] Update `README.md` TOC, Overview, and `## ✨ Features` section — replace the 6-bullet stub with a concise, scannable pillar summary (10–12 pillars covering Dual-Pane/Browsing, 40-Tool Offline Suite, Dual-Engine Media Player, Images/PDF/Office/Archives, Networking/Cloud/Sync/Servers, Download Manager, Security/Vault, Elevated Access/System Integration, Customization/Accessibility/18 Languages, Desktop Companions) with prominent links to `FEATURES.md`, and remove the stale screenshot HTML comment at line 102
- [x] [T003] [P] Fix `README.md` factual discrepancies — upgrade `## ⚖️ FOSS Edition vs. Store Edition` to an accurate 3-column matrix (**FOSS** vs. **Google Play** vs. **Amazon Appstore**: no Crashlytics SDK in any flavour, Google Play opt-in Firebase Analytics only, Amazon zero Firebase/GMS, local opt-in `CrashReportManager`, accurate Google Drive/OneDrive/Dropbox/Box/Open Cloud/RClone/Billing/Rating/FOSS Updater rows); update Windows & Linux Companion tables with **Remote TV Download Manager**, **18 Languages**, Windows **Multi-NIC Subnet UDP Broadcast (port 8086)** discovery, Linux `--tag v2.3.9`, and experimental **FreeBSD** source-build note
- [x] [T004] Sync minor outdated details in `UFM-Windows/README.md` (17 → 18 languages with Polish, add Remote TV Download Manager, verify UDP subnet broadcast discovery) and `UFM-Linux/README.md` (`--tag v2.1.8` → `--tag v2.3.9`, ensure Remote TV Download Manager and 18 languages are listed)

### Track B — New Root-Level `FEATURES.md` (15 Functional Areas)
> **Owned files:** `FEATURES.md`

- [x] [T005] [P] Create `FEATURES.md` header, cross-links (`README.md`, `CHANGELOG.md`, `size.md`, `THIRD_PARTY_NOTICES.md`, companion READMEs), Platform & Store Flavour availability legend, OS API / ABI notes, and clickable GitHub-slugged Table of Contents for all 15 functional areas
- [x] [T006] Author `FEATURES.md` Areas 1–3: (1) File Browsing, Navigation & Workspace Modes, (2) Core File Operations, Transfers, Integrity & Organization, and (3) Search, Storage Indexing & Storage Cleaners
- [x] [T007] Author `FEATURES.md` Areas 4–6: (4) Video Playback (`libmpv` Pro + ExoPlayer, 40 formats in collapsible `<details>`, shaders, subtitles, PiP, Twin Window) & all 7 Offline Video Tools, (5) Audio Playback (41 formats in `<details>`, lyrics/CD+G, Music Tagger) & all 7 Offline Audio Tools, and (6) Images (universal formats + 27 Camera RAWs in `<details>`, non-destructive editor, Media Gallery, Slideshow, Mobile Swipe Cleaner) & all 8 Offline Image Tools + GIF Creator
- [x] [T008] Author `FEATURES.md` Areas 7–9: (7) PDF Viewer & all 14 Offline PDF Tools, (8) Office Documents, E-Books, Text/Code Editor (30+ languages in `<details>`), Multi-Format Archive Manager (incl. RAR5 & ZSTD) & First-Page Document Thumbnails, and (9) Unified Tools Hub (master 40-tool catalog in `<details>`) & Productivity Suite (Smart Bookmark Hub, Notepad, Document Scanner)
- [x] [T009] Author `FEATURES.md` Areas 10–12: (10) Local Networking (SMB2/3, SFTP/SCP, FTP/FTPS, WebDAV, NFSv2–4, DLNA), Cloud Storage (S3, WebDAV, exact 7 built-in RClone providers, Store OAuth clouds) & Basic/Advanced/Instant Sync, (11) Built-in File & Media Servers (FTP, SFTP, DLNA Server & DMR, HTTPS Web Remote Manage), Pairing, Premium Share, TV Remote (Bluetooth HID & ADB) & ADB Terminal, and (12) Download Manager (Multi-Segment HTTP/HTTPS, Zero-Seeding BitTorrent 2.0, Smart Link Router, Remote TV Download Manager, Force Recheck, Checksums)
- [x] [T010] Author `FEATURES.md` Areas 13–15: (13) Security, Privacy, Encryption (Vault, `.ufmenc`, App Lock, Protected Files, Conscrypt TLS 1.3 / TOFU) & Exact 3-Flavour Matrix, (14) Elevated Access (Built-in Wireless ADB, Porter, Shizuku, Shevery, Root), SAF `UfmDocumentsProvider`, Pickers, Favorite Notification Badges, Widgets & Quick Settings Tiles, and (15) UI/UX (3 Mobile UI Styles, 15 Themes, Colorblind Mode, Icons/Tiles, Onboarding, Encrypted Backup/Auto-Backup, Native Android TV 488 layouts, 18 Languages in `<details>`) & Windows/Linux Desktop Companions

---

## Code Review
- [x] [T011] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval)

---

## Polish & Testing
- [x] [T012] [P] Run automated Python Markdown validation script to verify every `#anchor` TOC link (GitHub heading-slug match) and every relative file/image link across `README.md`, `FEATURES.md`, `UFM-Windows/README.md`, and `UFM-Linux/README.md`, plus verify all source-code counts (40 tools, 7 RClone providers, 40 video / 41 audio / 27 RAW extensions, 18 languages, 15 Mobile / 4 TV themes, 3-flavour flags)
- [x] [T013] Update `CHANGELOG.md` with a single batched documentation entry under `## [2.3.9]` (no version bump) covering the `README.md` overhaul, new `FEATURES.md`, companion README sync, and `/tasks` skill update; verify `SECURITY.md` and `app/build.gradle.kts` are untouched via `git status`
- [x] [T014] Stage all feature documentation and planning changes (excluding any unrelated dirty submodules or untracked scratch files) and make a git commit
- [x] [T015] Run `/reddit` (producing `.plans/reddit-post.md`) — pre-approved; do not pause for approval
