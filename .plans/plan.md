# Implementation Plan: Comprehensive Documentation Overhaul (`README.md` Update + In-Depth `FEATURES.md`)

**Spec Reference:** `.plans/spec.md`  
**Target Version Baseline:** `2.3.9` (`appVersionCode = 340` Mobile / `341` TV)

---

## Goals

Deliver a 100% codebase-verified, two-tier documentation suite for **Ultimate File Manager Pro (UFM)**:
1. Upgrade `README.md` from a 6-bullet feature stub into an accurate, high-impact, scannable repository landing page with all audited factual discrepancies fixed and direct links to `FEATURES.md`.
2. Create a new root-level `FEATURES.md` exhaustively documenting **every functionality** across **15 functional areas** (Android Mobile, Android TV / Fire TV, Windows Companion, Linux Companion) with explicit Platform and Store Flavour (`FOSS` / `Google Play` / `Amazon`) availability.
3. Verify every Markdown relative link and GitHub TOC anchor programmatically, and record a single batched documentation entry under `## [2.3.9]` in `CHANGELOG.md` (no version bump).

---

## Architecture Overview

### Two-Tier Documentation Strategy
- **`README.md` (Landing Page / Executive Overview):** Stays concise (~440–480 lines). Preserves all currently accurate sections (Download Releases, APK Architecture Guide, App Size & Storage Footprint, Build Commands, AI Usage & QA, Community, License), upgrades `## ✨ Features` into a clean pillar summary with a prominent callout to [`FEATURES.md`](FEATURES.md), and corrects all 4 audited discrepancies.
- **`FEATURES.md` (Complete Technical & User Reference):** Root-level companion document structured into **15 logical functional areas** using consistent Markdown hierarchy, scannable tables (40-tool catalog, format lists, protocol matrices, 3-flavour matrix, 18 languages), and a standardized availability badge legend:
  - Platforms: `Mobile`, `Android TV`, `Mobile-only`, `TV-only`, `Windows`, `Linux`
  - Store Flavours: `All Flavours` (FOSS + Google Play + Amazon), `Google Play & Amazon`, `Google Play only`, `FOSS only`

### Non-Overlapping Parallel Execution Tracks
For `/tasks` and `/implement`, work partitions cleanly with zero file conflicts:
- **Track A (`README.md`, `UFM-Windows/README.md`, `UFM-Linux/README.md`)**: All edits to root `README.md` plus syncing minor stale details in both companion READMEs.
- **Track B (`FEATURES.md`)**: Full creation of `FEATURES.md` covering Areas 1–15, using collapsible `<details>` blocks for long format/extension tables and lengthy catalogs.
- **Track C (Verification & `CHANGELOG.md`)**: Automated TOC anchor & relative link validation across `README.md` and `FEATURES.md`, truthfulness verification against source counts, and batched `CHANGELOG.md` entry under `## [2.3.9]`.

---

## Files to Create

### `FEATURES.md` — Exhaustive Area-by-Area Functionality Reference
- **What:** Root-level Markdown reference covering every single feature in UFM v2.3.9 across Android Mobile, Android TV / Fire TV, Windows Companion, and Linux Companion.
- **Key details (exact section architecture):**
  - **Header, Cross-Links & Availability Legend:** Links to `README.md`, `CHANGELOG.md`, `size.md`, `THIRD_PARTY_NOTICES.md`, `UFM-Windows/README.md`, `UFM-Linux/README.md`; Platform & Flavour legend; OS API & ABI notes (`API 28+` for `libtorrent4j` & Bluetooth HID, `API 30+` for Built-in Wireless ADB, `API 31+` for Material You & Glassmorphism blur, `API 37` Local Network Permission; `arm64-v8a` + `armeabi-v7a` for native `libmpv`/`FFmpeg`/`libass`/`libmp3lame`/`RNNoise`).
  - **Table of Contents:** Clickable GitHub-slugged links to all 15 sections.
  - **Section 1 — File Browsing, Navigation & Workspace Modes:** Standalone, Tabbed Browser (`Mobile-only`), Dual-Pane Twin Window (10%–90% split, cross-pane Copy/Move/Compare, embedded video player), Flat View, 4 Main Menu View Modes (Modern Categorized with 9 sections, Classic List, Classic Grid, `Mobile-only` Custom Canvas Bento Dashboard with 6 card types / 3 frame styles / 5 wallpaper sources / undo-redo / privacy-redacted `.ufmcanvas` presets), Custom Tiles, Quick Access (Floating Bottom Dock & Edge Swipe Drawer), 7 Browser View Modes, Natural Sorting, Multi-Facet Filtering, AES-256-GCM Encrypted Per-Folder Overrides, Storage Usage Bars, Hardware Keyboard & Vim Mode (22 bindings).
  - **Section 2 — Core File Operations, Transfers, Integrity & Organization:** 10-Slot Multi-Clipboard, Transfer Engine & Pre-flight Safeguards (FAT32 >4 GB block, conflict resolution, retries, foreground `TransferService`, sparse files), Unified Background Tasks Queue (12 task types, Attention/Active/Paused/History, Vault redaction), Single-Pass Checksums (`CRC32`, `MD5`, `SHA-1`, `SHA-256`, `SHA-512`) & Manifests + Cross-Pane File Compare, Batch Rename (pattern tokens, find/replace, live diff, conflict checks) & EXIF Photo Renamer, Rich File Properties (APK/XAPK AXML & signing cert viewer, POSIX/SELinux/symlinks, audio & FFmpeg stream details), File Tags (bi-directional EXIF `XPKeywords`), Safe USB/SD Eject (`Os.sync`, open-FD drain, `sm unmount`), Multi-Backend Recycle Bin & Per-Folder Delete Rules, Smart Sort (4 modes, local/SAF/network, presets, Undo, widget), App Manager & Debloater.
  - **Section 3 — Search, Storage Indexing & Storage Cleaners:** SQLite + FTS4 Local Storage Indexer (incremental updates, live `FileObserver` + `MediaStore` watchers, manual "Index Now" / "Refresh Index"), Global Search Query DSL (`size>`, `size<`, `ext:`, `*.ext`, `type:`, `date:Nd`, `folder:`), Storage Analyzer (categories, top 50 folders, top 200 files, old >180d, junk, incomplete downloads, app usage, recommendations), Duplicate Finder (3 methods: Size+Name, Content Hash, offline 64-bit dHash Perceptual Image Similarity; retention policies), Empty Folder Cleaner (`EMPTY`, `NOMEDIA_ONLY`, `NESTED_EMPTY`, symlink-safe), Folder Large Files Finder.
  - **Section 4 — Video Playback & Video Tools (7 Offline Tools):** Dual-Engine Architecture (`libmpv` 0.41.0 Pro + `libass` 0.17.5 + FFmpeg 8.1.2 vs. Media3 ExoPlayer Standard with progressive recovery ladder & auto-heal), all 40 video extensions, HW/SW decoding (`AUTO`/`HW`/`HW+`/`SW`), Renderers (`gpu-next` Vulkan/OpenGL, `vo=gpu` OpenGL ES), Quality Profiles (`FAST`/`BALANCED`/`HIGH`), Motion Interpolation, HDR-to-SDR Tone Mapping (5 modes), Debanding, Picture Tuning, Anime4K v4 (7 bundled shaders, 3 presets) & custom `.glsl`/`.hook` Shader Manager, `mpv.conf` editor, Subtitles (`libass`, dual subtitles, 11 formats, full style customizer), A/V Delay Sync (`±10,000 ms`), Aspect/Zoom/Pan (`1.0x–4.0x`), Speed (`0.25x–4.0x`) & Mobile Hold-for-Speed Ruler, Touch Gestures, A-B Loop, Frame Step, Lossless PNG Screenshots, Chapters, Sleep Timer, 21-Action Controls Customizer, PiP & Background Audio, Mobile Mini-Player, Playback History & Resume (100 entries, Vault privacy guard), Twin Window Side-by-Side Dual Player, Video Thumbnail Timestamp, + **Table of all 7 Offline Video Tools** (`Trim`, `Join`, `Crop`, `Rotate`, `Remove Sound`, `Change Speed`, `Video to GIF`).
  - **Section 5 — Audio Playback, Lyrics, Music Tagger & Audio Tools (7 Offline Tools):** All 41 audio extensions (Standard, Cinema/Surround, Audiophile/Lossless, MIDI/Trackers), Foreground `UFMPlaybackService` (Media3 `MediaSession`, Queue, audio focus, headset disconnect), Audio Tuning (Volume Boost 100–200%, 5-band EQ with 6 presets, Pitch Correction), Synchronized Lyrics (`.lrc`, ID3/Vorbis) & CD+G Karaoke (`.cdg`), Mobile Music Tagger (JAudioTagger, 13 fields, batch edit, auto-number, filename↔tag, MusicBrainz diff lookup, Apple Music/Deezer/Cover Art Archive cover aggregator), + **Table of all 7 Offline Audio Tools** (`Video to MP3`, `Cut Audio`, `Convert Audio` [MP3 LAME/M4A AAC/WAV/FLAC/OGG], `Join Audio`, `Remove Silence`, `Speed & Pitch`, `Voice Cleaner` [RNNoise neural AI]).
  - **Section 6 — Images, Media Gallery, Slideshow, Swipe Cleaner & Image Tools (8 Offline Tools + GIF Creator):** Universal Image Format table (Common/Animated, AVIF/AV1, HEIC/HEIF, JXL, HDR/EXR, SVG/SVGZ incl. SMIL animated, Design/3D, and all **27 Camera RAW formats** via 3-tier pipeline + LibRaw 0.22.3), Zero-Flash Image Viewer & Non-Destructive Editor (draw, crop, text, rotate, undo), Media Gallery (All Local Storages, Items/Albums, Edit Mode), Slideshow (mixed image+video, network streaming, auto-advance), Mobile **Swipe Cleaner Mode** (4-way Tinder triage, Protected Files guard, Grid/List Review screen), + **Table of all 8 Offline Image Tools + GIF Creator** (`Compress to Exact Size`, `Resize`, `Remove Background` [ONNX U²-Net-P], `Convert Format`, `Copy Text OCR` [Tesseract 5], `Scan QR/Barcodes` [ZXing + 90° fallback], `Photo Collage` [2–9 photos, 20+ templates], `Remove Location / EXIF Suite`, `GIF Creator`).
  - **Section 7 — PDF Viewer & PDF Tools (14 Offline Tools):** Built-in `PdfRenderer` PDF Viewer (0.25×–8.0× zoom, password-protected PDF support) + **Table of all 14 Offline PDF Tools** (`Edit/Fill & Sign`, `Images to PDF`, `Merge`, `Split`, `Lock/Unlock` 256-bit AES, `PDF to Word`, `Word to PDF`, `PDF to Images`, `Searchable OCR PDF`, `Watermark`, `Crop Margins`, `Remove Blank Pages`, `Extract Images`, `Markdown to PDF`).
  - **Section 8 — Office Documents, E-Books, Text/Code Editor, Archives & Document Thumbnails:** Presentation Viewer (`.pptx`/`.ppt`/`.odp`), Spreadsheet Viewer (`.xlsx`/`.xls`/`.csv`), Word/RTF/Visio viewing, EPUB 2/3 E-Book Reader (TOC, 4 sizes, 4 themes, 200-book sync, JS disabled), Text & Code Viewer/Editor (**30+ syntax-highlighted languages**, dot-configs, subtitles, M3U, edit & atomic save-back), Multi-Format Archive Manager & Built-in Browsers (`.zip` AES-256, `.7z`, `.rar` RAR1.5–RAR5 + encrypted + multi-volume split RARs via native Go `rardecode/v2`, `.tar.*`, `.gz`/`.bz2`/`.xz`/`.zst`; browse/preview/add/move/delete inside archives), First-Page Document & Media Thumbnail System (7 document categories + media/RAW/APK, 512px WebP + Room Local & Network caches, Vault privacy guard).
  - **Section 9 — Unified Tools Hub (40-Tool Master Catalog) & Productivity Suite:** Tools Hub (instant ranked search, 6 category chips, Recently Used, Main Menu pinning, internal multi-storage file/folder pickers, inline Save Location + custom filename, WorkManager execution; 40 Mobile / 39 TV), Smart Bookmark Hub & Offline Reader (`Mobile-only`), Built-in Notepad, Document Scanner (`Mobile-only`).
  - **Section 10 — Local Networking, Cloud Storage & Folder Sync:** Protocol Matrix (Native Go SMB2/3 with Server Mode & parallel transfers & LAN discovery, SFTP & SCP with PPK/keys & TOFU, FTP/FTPES/FTPS with Conscrypt TLS & TOFU, Native Go WebDAV, Native C `libnfs` NFSv2/v3/v4 with dual-phase discovery, DLNA/UPnP client), Cloud & Object Storage (AWS S3, IDrive e2, Custom S3, WebDAV Cloud, exact **7 built-in RClone providers** [Filen, Drime, Mega, Koofr, Premiumize, Proton Drive, + Box on Store], Store-only Google Drive / Dropbox / Google-Play-only OneDrive), Basic Folder Sync & Advanced Sync (Local↔Network/Cloud & Local↔Local, Upload/Download/Two-Way Bidirectional with SHA-256 tracking, 4 conflict strategies, recursive `FileObserver` Instant Sync with foreground service & boot restart, granular filters).
  - **Section 11 — Built-in File & Media Servers, Remote Control, Pairing & Sharing:** FTP Server (port 2121), SFTP Server (port 2222), DLNA Media Server (port 8200) & DLNA Media Renderer/DMR (port 8201), Embedded HTTPS Web Remote Manage Server (port 8444), Wi-Fi Device/TV Pairing (port 8085 + biometric Mobile→TV settings transfer), Premium Share (QR+PIN LAN Web Share & ADB Push), Remote APK/XAPK/APKS Sideloading, Mobile TV Remote Control (Bluetooth HID + ADB over Wi-Fi), ADB Terminal & On-Device Wireless Debugging Pairing.
  - **Section 12 — Download Manager:** Multi-Segment HTTP/HTTPS Engine (1–16 connections, work-stealing, `.ufmpart`, live speed limiter, priority queue, power/network/roaming constraints, schedules, batch URL & wildcard expander up to 500 URLs, auto-categorization, encrypted credentials), Privacy-Hardened BitTorrent 2.0 / Magnet Engine (`libtorrent4j`, Android 9+, `active_seeds = 0`, immediate swarm ejection, Legal gate, selective file tree), Smart Link Router / System-Wide HTTP Interceptor, Remote TV Download Manager, Force Recheck, Low-RAM/Crash Resume Recovery, Streaming MD5/SHA-256 Checksum Verification.
  - **Section 13 — Security, Privacy, Encryption & Store Flavour Matrix:** Hardware-backed AES-256-GCM Encrypted Vault (AndroidKeyStore, PBKDF2 260k PIN + 16-char recovery code with 60s clipboard clear, encrypted metadata, `vault_mirror`, `FLAG_SECURE`, privacy guards), High-Throughput In-Place `.ufmenc` Encryption (1 MB chunks, single-pass zero-temp folder streaming, `UfmPasskeyManager`), Mobile App Lock (PIN/Password/Biometric, 4 timeouts, 5-attempt lockout), Protected Files Delete Guard & Protected Storage Staging, Transport & Privacy Hardening (Conscrypt TLS 1.3, BouncyCastle 1.84, Netty 4.1.136.Final, cleartext disabled except loopback, TOFU pinning, stripped ONNX `TelemetryInitializer`, opt-in local `CrashReportManager`, `allowBackup="false"`), and **Exact 3-Flavour Matrix** (FOSS vs. Google Play vs. Amazon Appstore).
  - **Section 14 — Elevated Access, System Integration, Widgets, Shortcuts & Notification Badges:** 4 Non-Root Elevated Backends (UFM Built-in Wireless ADB, Porter SDK 0.7.0, Shizuku, Shevery) + Root Access, `UfmDocumentsProvider`, custom `SafPickerActivity` (incl. Ringtone Picker), `OpenWithActivity`, `ShareReceiverActivity`, `PackageInstallerActivity`, Favorites & Notification Badges (`1`–`99+`, 15m/30m/1h background monitoring, diagnostics), Mobile Pinned Shortcuts, Android TV Preview Channels, 3 Home Screen Widgets, 3 Mobile Quick Settings Tiles.
  - **Section 15 — UI/UX, Customization, Accessibility, Onboarding, Backup, Android TV, 18 Languages & Desktop Companions:** 3 Mobile UI Styles (Default, Glassmorphism, Material Design), 15 Mobile / 4 TV Curated Themes, Material You, Encrypted `.UFMTheme` Theme & Icon Packs, Colorblind Mode (3 palettes × 3 contrast tiers), Font Size, 6 Filename Display Modes, Long-Press & Controls Timeout, Left-Handed FAB, Mobile Tooltips & TalkBack, App-Wide Icon Customization (10 categories, 150+ icons), Per-Folder Custom Icons (incl. `.ico`), Shareable `UFMP` Tile Color Codes, Toolbar (40+ toggles) & 5-slot Floating Quick Action Bar, Live View Style Customizer, 13-Step Onboarding Wizard & 12-Step Interactive Browser Guide, Selective Encrypted Settings Backup (`.UFMConfig`) & Scheduled Auto Backup, Native Android TV (488 `_tv.xml` layouts, 3-state D-pad focus), **18-Language Table**, Windows Companion (`UFM-Windows/`), and Linux Companion (`UFM-Linux/`, incl. experimental FreeBSD source build).

---

## Files to Modify

### `README.md` — Landing Page Overhaul & Factual Corrections
- **What:** Expand `## ✨ Features`, add `FEATURES.md` cross-links, fix 4 audited inaccuracies, and remove stale screenshot comment.
- **Key details (exact line targets in current `README.md`):**
  1. `README.md:19-33` (TOC) — Add `- [Complete Feature Reference (FEATURES.md)](FEATURES.md)`.
  2. `README.md:36-44` (Overview) — Update overview paragraph to highlight UFM's all-in-one workstation capabilities (40-tool offline suite, dual-engine media player, download manager, encrypted vault, desktop companions) and link to `FEATURES.md`.
  3. `README.md:90-98` (`## ✨ Features`) — Replace 6 bullets with a crisp, categorized pillar summary (~10–12 bullets) + a prominent `> [!TIP]` callout linking to [`FEATURES.md`](FEATURES.md) for the complete area-by-area catalog.
  4. `README.md:102` — Remove stale `<!-- 📸 Screenshots — drop-in files ... -->` comment (verified all 4 `.jpeg` files exist in `docs/screenshots/`).
  5. `README.md:124-135` (`## ⚖️ FOSS Edition vs. Store Edition`) — Upgrade to an accurate 3-column comparison table (**FOSS (GitHub / F-Droid)** vs. **Google Play** vs. **Amazon Appstore**) correcting Analytics/Crashlytics, Box, OneDrive (Google Play only), Open Cloud protocols, Billing, Rating, and FOSS GitHub Self-Updater.
  6. `README.md:175-186` (`## 🖥️ Windows Companion App`) — Add rows for **Remote TV Download Manager** and **18 Languages**; fix discovery description to **Multi-NIC Subnet UDP Broadcast** (port 8086).
  7. `README.md:199-221` (`## 🐧 Linux Companion App`) — Add rows for **Remote TV Download Manager** and **18 Languages**; update `--tag v2.1.8` → `--tag v2.3.9`; add concise note on experimental **FreeBSD** source-build support in `install.sh`.

### `UFM-Windows/README.md` & `UFM-Linux/README.md` — Companion README Sync
- **What:** Sync minor outdated details identified during the audit so all repository READMEs agree.
- **Key details:**
  - `UFM-Windows/README.md`: Update language count `17` → `18` (with Polish `pl`), add **Remote TV Download Manager**, and verify multi-NIC UDP subnet broadcast description.
  - `UFM-Linux/README.md`: Update `--tag v2.1.8` → `--tag v2.3.9`, and ensure **Remote TV Download Manager** and **18 languages** are documented.

### `CHANGELOG.md` — Batched Documentation Entry
- **What:** Add a single batched entry under `## [2.3.9]` (no version bump) documenting the `README.md` overhaul, new `FEATURES.md` reference, and `/tasks` skill update.

---

## Data Model

N/A (documentation-only change; no database, SharedPreferences, or Kotlin data model changes).

---

## Dependencies

- **Zero new app or build dependencies.**
- Uses existing local Python 3 solely for automated Markdown TOC anchor and relative-link validation during verification.

---

## Test Plan

1. **Automated Link & Anchor Validation (Python script):**
   - Parse every `[label](#anchor)` in `README.md` and `FEATURES.md` and verify `#anchor` matches an actual heading slug generated by GitHub's slug algorithm.
   - Parse every relative file link (`[label](path)` / `src="path"`) in `README.md` and `FEATURES.md` and verify every target file exists on disk.
2. **Source-Truthfulness Verification:**
   - Cross-check all numeric counts in `README.md` and `FEATURES.md` against source:
     - 40 Tools Hub tools (`ToolCatalog.kt`: 14 PDF, 8 Image, 7 Video, 7 Audio, 4 Utilities; 39 on TV).
     - 7 registered RClone providers (`RCloneProviderData.kt`).
     - 40 video extensions, 41 audio extensions, 27 Camera RAW extensions (`FileViewerRouter.kt`).
     - 18 languages (`app/build.gradle.kts` `resourceConfigurations` / `res/values-*`).
     - 15 Mobile / 4 TV curated themes (`ThemeHelper.kt`).
     - 3-flavour `BuildConfig` flags (`app/build.gradle.kts`).
3. **Git Diff Hygiene:**
   - Run `git status` and `git diff --stat` to confirm **only** `README.md`, `FEATURES.md`, `CHANGELOG.md`, `.claude/skills/tasks/SKILL.md`, and `.plans/*` were touched (zero accidental code/resource edits, `SECURITY.md` untouched, no version bump).

---

## Risks & Mitigations

- **Risk:** GitHub TOC anchor links break due to emoji/punctuation slugging differences (e.g., `&`, `/`, `—`, emojis).
  - **Mitigation:** Run an automated Python GitHub-slug checker against every TOC link in both `README.md` and `FEATURES.md` before finishing.
- **Risk:** `README.md` becomes too long and loses landing-page clarity.
  - **Mitigation:** Keep `README.md`'s `## ✨ Features` section to ~10–12 concise, high-signal bullets and delegate all granular tables, format lists, and deep dives to `FEATURES.md`.
- **Risk:** Minor companion READMEs (`UFM-Windows/README.md`, `UFM-Linux/README.md`) remain slightly behind `README.md` (17 vs 18 languages, missing Remote Download Manager).
  - **Mitigation:** Kept explicitly out of scope per `spec.md`; will surface as a quick question in `/clarify` in case the user wants them synced too.
