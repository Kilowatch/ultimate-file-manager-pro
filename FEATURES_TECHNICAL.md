# Ultimate File Manager Pro — Complete Technical Feature Reference

> **Version Baseline:** `v2.3.9` (`versionCode 340` Mobile / `341` Android TV)
>
> **Quick Links:** [README](README.md) · [Plain-English Feature List](FEATURES.md) · [Changelog](CHANGELOG.md) · [App Size & Footprint](size.md) · [Third-Party Notices](THIRD_PARTY_NOTICES.md) · [Windows Companion](UFM-Windows/README.md) · [Linux Companion](UFM-Linux/README.md)

This document is the exhaustive, codebase-verified reference of every feature, format, protocol, offline tool, security control, and platform capability in **Ultimate File Manager Pro (UFM)** across **Android Mobile**, **Android TV / Fire TV**, **Windows**, and **Linux**.

---

## Availability Legend

| Badge | Meaning |
| :--- | :--- |
| `Mobile` | Available on Android phones and tablets |
| `Android TV` | Available on Android TV, Google TV, and Fire TV (D-pad / remote optimized) |
| `Mobile-only` | Available on Android phones & tablets only (not exposed on Android TV) |
| `TV-only` | Exclusive to Android TV / Fire TV builds |
| `Windows` / `Linux` | Available in the native desktop companion apps (`UFM-Windows/` / `UFM-Linux/`) |
| `All Flavours` | Included in FOSS (GitHub / F-Droid), Google Play, and Amazon Appstore builds |
| `Google Play & Amazon` | Included in Google Play and Amazon Appstore builds (omitted in FOSS) |
| `Google Play only` | Included in Google Play builds only (omitted in Amazon due to MSAL/GMS policy and in FOSS) |
| `FOSS only` | Included exclusively in FOSS builds (`za.kilowatch.ultimatefilemanager.foss`) |

> [!NOTE]
> **OS API & ABI Notes**
> - **Minimum OS:** Android 8.0 (API 26) across Mobile and Android TV.
> - **Android 9+ (API 28):** Required for the `libtorrent4j` BitTorrent 2.0 / Magnet engine and the Bluetooth HID TV Remote profile.
> - **Android 11+ (API 30):** Required for UFM's Built-in Local Wireless ADB elevated backend.
> - **Android 12+ (API 31):** Required for Material You dynamic color theming and real-time Glassmorphism backdrop blur (`RenderEffect`).
> - **Android 17 (API 37):** Proactive `ACCESS_LOCAL_NETWORK` permission readiness for LAN discovery, SMB/NFS/FTP/SFTP/WebDAV, and built-in servers.
> - **Native Media ABIs:** `libmpv` 0.41.0, `FFmpeg` 8.1.2, `libass` 0.17.5, `libmp3lame` 3.100, and `RNNoise` native libraries are bundled on `arm64-v8a` and `armeabi-v7a` (see [size.md](size.md)); `x86` / `x86_64` builds use the Standard Media3 ExoPlayer engine.

---

## Table of Contents

1. [File Browsing, Navigation & Workspace Modes](#1-file-browsing-navigation--workspace-modes)
2. [Core File Operations, Transfers, Integrity & Organization](#2-core-file-operations-transfers-integrity--organization)
3. [Search, Storage Indexing & Storage Cleaners](#3-search-storage-indexing--storage-cleaners)
4. [Video Playback & Video Tools (7 Offline Tools)](#4-video-playback--video-tools-7-offline-tools)
5. [Audio Playback, Synchronized Lyrics, Music Tagger & Audio Tools (7 Offline Tools)](#5-audio-playback-synchronized-lyrics-music-tagger--audio-tools-7-offline-tools)
6. [Images, Media Gallery, Slideshow, Swipe Cleaner & Image Tools (8 Offline Tools + GIF Creator)](#6-images-media-gallery-slideshow-swipe-cleaner--image-tools-8-offline-tools--gif-creator)
7. [PDF Viewer & PDF Tools (14 Offline Tools)](#7-pdf-viewer--pdf-tools-14-offline-tools)
8. [Office Documents, E-Books, Text/Code Editor, Archives & Document Thumbnails](#8-office-documents-e-books-textcode-editor-archives--document-thumbnails)
9. [Unified Tools Hub (40-Tool Master Catalog) & Productivity Suite](#9-unified-tools-hub-40-tool-master-catalog--productivity-suite)
10. [Local Networking, Cloud Storage & Folder Sync](#10-local-networking-cloud-storage--folder-sync)
11. [Built-in File & Media Servers, Remote Control, Pairing & Sharing](#11-built-in-file--media-servers-remote-control-pairing--sharing)
12. [Download Manager](#12-download-manager)
13. [Security, Privacy, Encryption & Store Flavour Matrix](#13-security-privacy-encryption--store-flavour-matrix)
14. [Elevated Access, System Integration, Widgets, Shortcuts & Notification Badges](#14-elevated-access-system-integration-widgets-shortcuts--notification-badges)
15. [UI/UX, Customization, Accessibility, Onboarding, Backup, Android TV, 18 Languages & Desktop Companions](#15-uiux-customization-accessibility-onboarding-backup-android-tv-18-languages--desktop-companions)

---

## 1. File Browsing, Navigation & Workspace Modes

### Workspace & Browser Modes
- **Standalone Browser** (`Mobile`, `Android TV`, `All Flavours`): Dedicated full-screen local/SAF (`FileBrowserActivity`) and network/cloud (`NetworkBrowserActivity`) file browsers with breadcrumb navigation, quick path jump, and synchronized Tools FAB / Floating Quick Action Bar.
- **Tabbed Browser** (`Mobile-only`, `All Flavours`): Multi-tab `ViewPager2` workspace (`TabbedBrowserActivity`) supporting mixed local, SAF, network, and cloud tabs with drag-to-reorder tab strip, persistent session restoration across restarts, and an interactive spotlight tour.
- **Dual-Pane Twin Window** (`Mobile`, `Android TV`, `All Flavours`): True side-by-side dual-pane browser (`TwinWindowActivity`) with a draggable **10%–90%** split divider (vertical or horizontal), independent local/SAF/network/cloud panes, direct cross-pane **Copy**, **Move**, and single-file **Compare**, plus an embedded single-pane or side-by-side dual video player (`TwinWindowPlayerFragment`).
- **Flat View** (`Mobile`, `Android TV`, `All Flavours`): Recursive directory flattening (`FlatViewActivity`) powered by the local index to view, sort, filter, and operate on all files beneath a root folder in a single flat list.

### Main Menu View Modes & Quick Access
- **4 Main Menu View Modes:**
  1. **Modern Categorized** (`Mobile`, `Android TV`): 9 collapsible sections organizing storage volumes, media categories, network/cloud locations, tools, servers, and utilities.
  2. **Classic List** (`Mobile`, `Android TV`): Compact vertical list layout.
  3. **Classic Grid** (`Mobile`, `Android TV`): Dense icon-tile grid layout.
  4. **Custom Canvas Bento Dashboard** (`Mobile-only`, `All Flavours`): Drag-and-drop bento dashboard featuring **6 card types**, **8 grid spans**, **3 frame styles**, **5 wallpaper sources**, full **undo/redo** history, and shareable **privacy-redacted `.ufmcanvas` presets** (strips personal paths/tokens before export).
- **Custom Tiles** (`Mobile`, `Android TV`, `All Flavours`): Pin folders, network shares, cloud drives, tools, or nested tile groups directly onto the Main Menu.
- **Quick Access** (`Mobile-only`, `All Flavours`): Configurable **Floating Bottom Dock** and **Edge Swipe Drawer** with real-time liquid-glass backdrop blur on Android 12+ (API 31+).

### View Modes, Sorting, Filtering & Keyboard Control
- **7 Browser View Modes** (`Mobile`, `Android TV`): `LIST_SMALL`, `LIST_MEDIUM`, `LIST_LARGE`, `LIST_XLARGE`, `GRID_SMALL`, `GRID_MEDIUM`, and `GRID_LARGE`.
- **Natural Alphanumeric Sorting** (`Mobile`, `Android TV`): Human-friendly numeric sorting (`File 2` before `File 10`) by Name, Size, Date Modified, or Type, with folders-first and ascending/descending toggles.
- **Multi-Facet Filtering** (`Mobile`, `Android TV`): Filter live by **File Type**, **Date Range**, **File Size**, **File Tags**, **Hidden Files**, **Date Grouping** headers, and custom **Extension** filters.
- **AES-256-GCM Encrypted Per-Folder Overrides** (`Mobile`, `Android TV`): Save independent view mode, sort order, and filter settings per directory—stored encrypted on disk so folder paths remain private.
- **Storage Usage Bars** (`Mobile`, `Android TV`): Live capacity and free-space meters on internal storage, SD cards, USB OTG drives, and supported network/cloud volumes.
- **Hardware Keyboard & Vim Shortcuts** (`Mobile-only`, `All Flavours`): **22 keyboard bindings** (`KeyboardShortcutHandler`) supporting Vim-style navigation (`j`/`k`/`h`/`l`/`g`/`G`), selection, clipboard (`y`/`x`/`p`), search (`/`), rename, delete, tab switching, and split-pane focus.

---

## 2. Core File Operations, Transfers, Integrity & Organization

### Multi-Clipboard, Transfers & Background Queue
- **10-Slot Multi-Clipboard** (`Mobile`, `Android TV`, `All Flavours`): Queue up to **10 independent clipboard slots** (`COPY`, `MOVE`, or `EXTRACT`) with mixed local, SAF, and remote network/cloud items, inspectable and pasteable into any destination.
- **Transfer Engine & Pre-flight Safeguards** (`Mobile`, `Android TV`, `All Flavours`):
  - **FAT32 >4 GB Hard Block:** Detects FAT32 target volumes and blocks >4 GB transfers before wasting I/O.
  - **Low-Space Soft Warning:** Checks destination free space before starting transfers.
  - **Conflict Resolution:** Interactive **Overwrite**, **Skip**, **Keep Both** (auto-rename), or **Cancel** with **Apply to All**.
  - **Resilience:** Automatic retry policy, foreground `TransferService` with persistent progress notification, and **sparse-file detection** to avoid unintended disk expansion.
- **Unified Background Tasks Queue** (`Mobile`, `Android TV`, `All Flavours`): Single dashboard tracking **12 task types** (transfers, archives, syncs, conversions, downloads, indexing, cleaners, etc.) grouped into **Attention**, **Active**, **Paused**, and **History** sections with live speed/ETA, **Pause / Resume / Cancel / Retry** controls, and automatic **Vault filename redaction** for sensitive operations.

### Integrity, Comparison, Renaming & Metadata
- **Single-Pass Checksums & Manifests** (`Mobile`, `Android TV`, `All Flavours`): Compute **`CRC32`**, **`MD5`**, **`SHA-1`**, **`SHA-256`**, and **`SHA-512`** in a single file read pass, auto-detect pasted hash types, generate standard checksum manifest files, and batch-verify directories against manifests.
- **Cross-Pane File Compare** (`Mobile`, `Android TV`, `All Flavours`): Compare selected files across Twin Window panes by size and cryptographic digest.
- **Batch Rename** (`Mobile`, `Android TV`, `All Flavours`): Rule-based bulk renamer supporting pattern tokens (`#` sequential counter, `$N` original name, `$F` filename, `$E` extension, `$Y`/`$M`/`$D` date tokens, `$U`/`$L` upper/lowercase), Find & Replace, live before/after diff preview, and pre-flight collision detection.
- **EXIF Photo Renamer** (`Mobile`, `All Flavours`): Rename photo libraries using embedded camera metadata tokens (`{YYYY}`, `{MM}`, `{DD}`, `{CAMERA}`, `{MODEL}`, etc.).
- **Rich File Properties** (`Mobile`, `Android TV`, `All Flavours`):
  - Logical size vs. **size-on-disk** with sparse-file warnings.
  - **POSIX permissions**, owner/group, **SELinux context**, and **symlink target** inspection.
  - **APK / XAPK / APKS Inspector:** Decodes binary `AndroidManifest.xml` (AXML), package ID, SDK versions, permissions, and **APK signing certificate** fingerprints.
  - Embedded **audio tags** and **FFmpeg media stream specifications** (video/audio/subtitle codecs, resolution, bitrate, frame rate, color space).
- **File Tags** (`Mobile`, `Android TV`, `All Flavours`): Custom color-coded tags with **bi-directional EXIF `XPKeywords` & `UserComment` sync** for JPEG/photo interoperability across devices and desktop tools.

### Storage Lifecycle, Organization & System Actions
- **Safe USB / SD Eject** (`Mobile`, `Android TV`, `All Flavours`): Flushes kernel buffers (`Os.sync`), drains open file descriptors, invokes `sm unmount` where permitted, and prunes hot-plugged volume caches cleanly.
- **Multi-Backend Recycle Bin & Per-Folder Delete Rules** (`Mobile`, `Android TV`, `All Flavours`):
  - Soft-delete recovery across **Local**, **SAF**, **Elevated**, and **Network** backends with one-tap Undo snackbar and configurable auto-delete retention (default **30 days**).
  - **Per-Folder Delete Rules:** Configure individual folders as `INHERIT`, `RECYCLE_BIN`, or `PERMANENT_DELETE`.
- **Smart Sort** (`Mobile`, `Android TV`, `All Flavours`): Automated folder organizer supporting **4 sorting modes** (**Type**, **Size**, **Date**, **Custom Rules**) across **Local**, **SAF**, and **Network** storage, with reusable saved presets, manifest-backed **Undo**, and a dedicated **Home Screen Widget** (`Mobile`).
- **App Manager & Debloater** (`Mobile`, `Android TV`, `All Flavours`): Dedicated **User Apps**, **System Apps**, and **Debloater** tabs with batch **APK / split-APK / XAPK extraction & backup**, package details, and elevated uninstall/disable support.
- **Quick Media & Document Actions** (`Mobile`, `Android TV`, `All Flavours`): Direct **Set as Ringtone**, **Set as Wallpaper**, and **Convert to PDF** actions from file context menus.

---

## 3. Search, Storage Indexing & Storage Cleaners

- **SQLite + FTS4 Local Storage Indexer** (`Mobile`, `Android TV`, `All Flavours`):
  - Full-text SQLite FTS4 index for near-instant filename and metadata lookups across internal storage and external volumes.
  - Incremental background updates driven by live **`FileObserver`** and **`MediaStore`** watchers, plus manual **"Index Now"** / **"Refresh Index"** triggers and **per-volume opt-out**.
- **Global Search with Query DSL** (`Mobile`, `Android TV`, `All Flavours`):
  - Instant indexed search with structured query operators: `size>` / `size<` (e.g., `size>50MB`), `ext:` / `*.ext`, `type:` (image, video, audio, doc, archive, apk), `date:Nd` (modified within N days), and `folder:` scope filters.
- **Storage Analyzer** (`Mobile`, `Android TV`, `All Flavours`):
  - Visual category breakdown (Videos, Images, Audio, Documents, Archives, APKs, System/Other).
  - Actionable drill-downs for **Top 50 Largest Folders**, **Top 200 Largest Files**, **Old Files (>180 days)**, **Junk / Cache Files**, **Incomplete / Truncated Downloads**, **App Storage Usage**, and guided **Cleanup Recommendations**.
- **Duplicate Finder** (`Mobile`, `Android TV`, `All Flavours`):
  - Runs **storage-wide** or scoped to a **single folder**.
  - **3 Detection Methods:** (1) **Size + Name**, (2) **Cryptographic Content Hash**, and (3) **Offline 64-bit dHash Perceptual Image Similarity** (≥88% match threshold to catch resized/recompressed near-duplicate photos).
  - **Retention Policies:** `Ask`, `Keep Oldest`, `Keep Newest`, or `Keep Most Complete` (highest resolution / largest file).
- **Empty Folder Cleaner** (`Mobile`, `Android TV`, `All Flavours`): Detects and safely removes `EMPTY`, `NOMEDIA_ONLY`, and `NESTED_EMPTY` directories with symlink protection and automatic exclusion of protected Android system directories.
- **Folder Large Files Finder** (`Mobile`, `Android TV`, `All Flavours`): Rapidly scans any directory for large files (default **≥10 MB**, up to **500 results**) sorted by size for quick reclamation.

---

## 4. Video Playback & Video Tools (7 Offline Tools)

### Dual-Engine Video Architecture
- **Pro Engine (`libmpv` 0.41.0 + `libass` 0.17.5 + `FFmpeg` 8.1.2 + `libdav1d` 1.6.0)** (`Mobile`, `Android TV`, `All Flavours`, `arm64-v8a` & `armeabi-v7a`): Full software/hardware codec coverage (including 8-bit SDR & 10-bit HDR software AV1 via `libdav1d`), ASS/SSA styled subtitles, Vulkan/OpenGL shaders, HDR tone mapping, and custom `mpv.conf` tuning.
- **Standard Engine (Media3 ExoPlayer)** (`Mobile`, `Android TV`, `All Flavours`, all ABIs): Lightweight native Android playback engine with hardware MediaCodec integration.
- **Progressive Recovery Ladder, Instant Unplayable-Codec Fallback & Auto-Heal:** Automatically steps down renderer/decoder tiers on driver faults (preserving playback position on software-decode retries), immediately falls back to Standard Engine if a stream's video codec has no available decoder, and recovers cleanly from corrupted `mpv.conf` configs via `.bak` backup restoration.

<details>
<summary><strong>All 41 Supported Video Formats & 11 Subtitle Formats (Click to expand)</strong></summary>

#### Video Extensions (41)
| Category | Extensions |
| :--- | :--- |
| **Standard Web & Media** | `.mp4`, `.mkv`, `.avi`, `.mov`, `.wmv`, `.webm`, `.flv`, `.3gp`, `.ts` |
| **Motion JPEG** | `.mjpeg`, `.mjpg`, `.mjp` |
| **Apple & Mobile** | `.m4v`, `.qt`, `.3g2`, `.3gp2` |
| **Camcorder & Transport Streams** | `.m2ts`, `.mts`, `.m2t`, `.tp`, `.trp` |
| **DVD & MPEG Streams** | `.vob`, `.evo`, `.mpg`, `.mpeg`, `.mpe`, `.m1v`, `.m2v`, `.mpv` |
| **Flash, Ogg & Windows Media** | `.f4v`, `.ogv`, `.ogm`, `.rm`, `.rmvb`, `.asf`, `.wm` |
| **Broadcast, Camcorder & 3D** | `.mxf`, `.dv`, `.divx`, `.xvid`, `.mk3d` |

#### Subtitle Extensions (11)
`.srt`, `.vtt`, `.ass`, `.ssa`, `.sub`, `.lrc`, `.smi`, `.sami`, `.ttml`, `.sbv`, `.dfxp`

</details>

### Playback Engine Controls & Video Processing
- **Hardware & Software Decoding:** `AUTO`, `HW`, `HW+`, and `SW` modes with per-codec hardware toggle support (`h264`, `hevc`, `mpeg4`, `mpeg2`, `vp8`, `vp9`, `av1`).
- **Renderers & Quality Profiles:** `AUTO`, `gpu-next` (Vulkan / OpenGL), and `vo=gpu` (OpenGL ES) renderers paired with `FAST`, `BALANCED`, and `HIGH` scaling/quality presets.
- **HDR, Motion & Picture Tuning:**
  - **HDR-to-SDR Tone Mapping:** `AUTO`, `CLIP`, `REINHARD`, `HABLE`, and `BT.2390`.
  - **Motion Interpolation** and **Debanding** filters.
  - **Real-Time Picture Adjustments:** Brightness, Contrast, Saturation, Gamma, and Hue sliders.
- **Anime4K v4 & Custom GLSL Shader Manager:** Includes **7 bundled Anime4K v4 `.glsl` shaders** with **3 one-tap presets** (`Fast`, `Balanced`, `High`), plus a custom `.glsl` / `.hook` shader manager for user-supplied shaders.
- **Built-in `mpv.conf` Editor:** Edit advanced `libmpv` parameters directly in-app with automatic `.bak` recovery on launch failure.
- **Subtitles & Audio Sync:**
  - Native **`libass` ASS/SSA** rendering, **Dual Subtitles** (primary + secondary simultaneously), external subtitle loader, and full style customizer (font, size, colors, outline, shadow, vertical position).
  - **A/V & Subtitle Delay Sync:** Fine-grained **`±10,000 ms`** offset controls.
- **Viewport, Speed & Interactive Playback:**
  - **Aspect Ratios & Zoom/Pan:** `FIT`, `FILL`, `STRETCH`, `ORIGINAL`, `16:9`, `4:3`, `21:9`, plus smooth **1.0×–4.0×** pinch-to-zoom and pan.
  - **Playback Speed:** **`0.25×–4.0×`** control plus **Hold-for-Speed Ruler** (`Mobile-only`).
  - **Touch Gestures** (`Mobile-only`): Swipe for brightness, volume, and horizontal seek; double-tap seek.
  - **Pro Tools:** **A–B Loop**, **Frame-by-Frame Step**, **Lossless PNG Screenshots**, **Chapter Navigation**, **Sleep Timer**, and **Technical Stream Inspector**.
- **Customizable Controls, Multitasking & History:**
  - **21-Action Controls Layout Customizer:** Reorder or toggle player HUD actions.
  - **Picture-in-Picture (PiP)**, **Background Audio Mode**, and **Mobile Mini-Player Bar** (`Mobile-only`).
  - **Playback History & Resume:** Tracks up to **100 recent entries** with automatic **Vault privacy guard** (never logs Vault media).
  - **Twin Window Video Player:** Embedded single-pane playback or **Side-by-Side Dual Video Player** inside Twin Window.
  - **Video Thumbnail Timestamp:** Configurable frame extraction offset (`0%`, `10%`, `25%`, `50%`, `75%`).

### 7 Offline Video Tools (`FFmpeg` Powered)

| Tool | Description & Presets / Codecs | Platform |
| :--- | :--- | :--- |
| **Trim Video** | Cut start/end segments with fast lossless stream copy or frame-accurate re-encode | `Mobile`, `Android TV` |
| **Join Videos** | Concatenate multiple video clips seamlessly into a single MP4/MKV output | `Mobile`, `Android TV` |
| **Crop Video** | Crop frame dimensions with aspect-ratio presets (`16:9`, `9:16`, `1:1`, `4:3`, custom) | `Mobile`, `Android TV` |
| **Rotate Video** | Rotate `90°`, `180°`, `270°` or flip horizontally/vertically | `Mobile`, `Android TV` |
| **Remove Sound from Video** | Strip audio streams losslessly without re-encoding video | `Mobile`, `Android TV` |
| **Change Video Speed** | Speed up or slow down video & audio (`0.25×–4.0×`) with optional pitch sync | `Mobile`, `Android TV` |
| **Video to GIF** | Convert video clips to optimized animated GIFs with FPS, resolution, and palette control | `Mobile`, `Android TV` |

---

## 5. Audio Playback, Synchronized Lyrics, Music Tagger & Audio Tools (7 Offline Tools)

<details>
<summary><strong>All 41 Supported Audio Formats (Click to expand)</strong></summary>

| Category | Extensions |
| :--- | :--- |
| **Standard Web & Mobile (12)** | `.mp3`, `.wav`, `.ogg`, `.oga`, `.m4a`, `.m4b`, `.m4p`, `.aac`, `.flac`, `.alac`, `.opus`, `.wma` |
| **Surround & Cinema Audio (8)** | `.eac3`, `.ec3`, `.ac3`, `.dts`, `.dtshd`, `.truehd`, `.thd`, `.mka` |
| **Audiophile, Lossless & Voice (13)** | `.aiff`, `.aif`, `.aifc`, `.ape`, `.wv`, `.amr`, `.awb`, `.voc`, `.au`, `.snd`, `.qcp`, `.ra`, `.ram` |
| **MIDI & Tracker Modules (8)** | `.mid`, `.midi`, `.kar`, `.rmi`, `.mod`, `.xm`, `.it`, `.s3m` |

</details>

### Audio Playback, Tuning & Lyrics
- **Foreground `UFMPlaybackService`** (`Mobile`, `Android TV`, `All Flavours`): Built on Media3 **`MediaSession`** with full Queue Manager, `WakeLock` stability, automatic audio focus & ducking, headset-disconnect auto-pause, and rich lock-screen / notification transport controls.
- **Audio Tuning** (`Mobile`, `Android TV`, `All Flavours`):
  - **Volume Boost (`100%–200%`)** for quiet recordings.
  - **5-Band Equalizer** with **6 built-in presets** working consistently across both `libmpv` and Media3 ExoPlayer engines.
  - **Pitch Correction** during variable-speed playback.
- **Synchronized Lyrics & CD+G Karaoke** (`Mobile`, `Android TV`, `All Flavours`):
  - Reads sidecar **`.lrc`** files and embedded **ID3 / Vorbis / FLAC** lyrics tags.
  - Supports **tap-to-seek** on any lyric line, adjustable text size, and manual timing offset.
  - Native **CD+G (`.cdg`) Karaoke** graphic rendering synchronized with audio tracks.

### Mobile Music Tagger (`Mobile-only`, `All Flavours`)
- Powered by **JAudioTagger** supporting **MP3, FLAC, M4A, OGG, OPUS, WAV, and WMA**.
- Edit **13 metadata fields** (Title, Artist, Album, Album Artist, Track, Total Tracks, Disc, Year, Genre, Composer, Comment, Lyrics, Cover Art) with **batch multi-file editing**, **auto-track numbering**, and **filename ↔ tag** pattern conversion.
- **MusicBrainz Metadata Lookup:** Online acoustic/text tag lookup with a **field-by-field diff approval** screen before writing changes.
- **Online Cover Art Aggregator:** Fetches high-resolution album artwork across **Apple Music**, **Deezer**, and **Cover Art Archive**.

### 7 Offline Audio Tools

| Tool | Description & Presets / Codecs | Platform |
| :--- | :--- | :--- |
| **Video to MP3** | Extract audio tracks from video files to MP3 (`libmp3lame` 3.100) with selectable bitrate | `Mobile`, `Android TV` |
| **Cut Audio** | Trim start/end timestamps of audio tracks cleanly | `Mobile`, `Android TV` |
| **Convert Audio** | Transcode audio/video tracks to **MP3 (LAME 3.100)**, **M4A (AAC)**, **WAV**, **FLAC**, or **OGG** | `Mobile`, `Android TV` |
| **Join Audio** | Concatenate multiple audio files into a single continuous track | `Mobile`, `Android TV` |
| **Remove Silence** | Automatically detect and strip leading, trailing, and mid-track silence | `Mobile`, `Android TV` |
| **Speed & Pitch** | Independently adjust playback tempo and musical pitch | `Mobile`, `Android TV` |
| **Voice Cleaner & Noise Remover** | Offline **RNNoise** neural-network AI denoising to remove background hiss, hum, and room noise | `Mobile`, `Android TV` |

---

## 6. Images, Media Gallery, Slideshow, Swipe Cleaner & Image Tools (8 Offline Tools + GIF Creator)

<details>
<summary><strong>All Supported Image Formats & 27 Camera RAW Formats (Click to expand)</strong></summary>

#### Standard, Modern, Vector & Design Formats (39)
| Category | Extensions |
| :--- | :--- |
| **Common & Animated** | `.jpg`, `.jpeg`, `.png`, `.apng`, `.gif`, `.webp` |
| **Modern Compressed & HDR** | `.heic`, `.heif`, `.hif`, `.avif`, `.avifs`, `.jxl` (JPEG XL), `.hdr`, `.exr` |
| **Vector (incl. SMIL Animated SVG)** | `.svg`, `.svgz`, `.wmf`, `.emf` |
| **Professional & Textures** | `.tiff`, `.tif`, `.tga`, `.targa`, `.dds` |
| **Design & Graphics Projects** | `.psd`, `.psb`, `.ai`, `.xcf`, `.kra`, `.clip` |
| **Legacy & Bitmaps** | `.bmp`, `.ico`, `.cur`, `.ani`, `.wbmp`, `.pcx`, `.pbm`, `.pgm`, `.ppm`, `.pnm` |
| **Stereoscopic 3D** | `.mpo`, `.jps`, `.pns` |

#### Camera RAW Formats (27 — 3-Tier Pipeline + Native LibRaw 0.22.3)
`.dng`, `.cr2`, `.cr3`, `.crw`, `.nef`, `.nrw`, `.arw`, `.srf`, `.sr2`, `.raf`, `.rw2`, `.orf`, `.pef`, `.ptx`, `.srw`, `.x3f`, `.erf`, `.kdc`, `.dcr`, `.k25`, `.mrw`, `.mos`, `.mef`, `.3fr`, `.rwl`, `.iiq`, `.raw`

</details>

### Viewing, Editing, Gallery, Slideshow & Triage
- **Zero-Flash Image Viewer & Non-Destructive Editor** (`Mobile`, `Android TV`, `All Flavours`):
  - Instant dark-background viewer with smooth pinch-to-zoom/pan, TV D-pad pan/zoom, live EXIF metadata inspector, and animated **APNG / GIF / WebP / SMIL SVG** playback.
  - Built-in non-destructive editor with **freehand drawing**, **crop**, **styled text annotations**, **90° rotation**, and a multi-step **undo stack**.
- **Media Gallery** (`Mobile`, `Android TV`, `All Flavours`): Unified gallery spanning **All Local Storages** (including hot-plugged SD/USB volumes) with **Images / Videos / Audio** filter chips, day-grouped **Items** timeline, **Albums** folder drill-down, instant search, and full multi-select **Edit Mode**.
- **Slideshow** (`Mobile`, `Android TV`, `All Flavours`): Mixed **image + video** slideshow deck streaming directly from **Local**, **SAF**, or **Network/Cloud** folders with configurable auto-advance timer, shuffle, repeat, and TV D-pad pan/zoom.
- **Swipe Cleaner Mode** (`Mobile-only`, `All Flavours`): Fast **4-directional Tinder-style photo/media triage** (**Keep**, **Delete**, **Skip**, **Undo**) with automatic **Protected Files guard** and a dedicated **Grid/List Review screen** before committing deletions—honoring Recycle Bin and Per-Folder Delete Rules.

### 8 Offline Image Tools + GIF Creator

| Tool | Description & Engine | Platform |
| :--- | :--- | :--- |
| **Compress to Exact Size** | Target a specific output file size (KB/MB) via iterative quality optimization | `Mobile`, `Android TV` |
| **Resize Image** | Batch resize by pixel dimensions, percentage, or preset aspect ratios | `Mobile`, `Android TV` |
| **Remove Background** | 100% offline AI subject segmentation powered by **ONNX Runtime 1.32** + **`u2netp.onnx`** | `Mobile`, `Android TV` |
| **Convert Image Format** | Batch convert between JPEG, PNG, WebP, BMP, and modern formats | `Mobile`, `Android TV` |
| **Copy Text from Image (OCR)** | Offline optical character recognition powered by **Tesseract 5** | `Mobile`, `Android TV` |
| **Scan QR Codes in Photos** | Decode QR codes and barcodes from images via **ZXing** with automatic **90° rotation fallback** | `Mobile`, `Android TV` |
| **Photo Collage** | Combine **2–9 photos** across **20+ customizable grid templates** | `Mobile`, `Android TV` |
| **Remove Location from Photos** | 3-tab EXIF suite: **EXIF Inspect**, **Privacy Clean** (strip GPS/camera metadata), and **Batch EXIF Rename** | `Mobile-only` |
| **GIF Creator** | Build animated GIFs from multiple photos with custom frame delay and resolution | `Mobile`, `Android TV` |

---

## 7. PDF Viewer & PDF Tools (14 Offline Tools)

### Built-in PDF Viewer (`Mobile`, `Android TV`, `All Flavours`)
- Powered by Android **`PdfRenderer`** with crisp **`0.25×–8.0×`** zoom, smooth scrolling, **TV D-pad page & pan navigation**, and **password-protected PDF** decryption.

### All 14 Offline PDF Tools

| Tool | Description | Platform |
| :--- | :--- | :--- |
| **Edit, Fill & Sign PDF** | Add text annotations, form fills, freehand signatures, and stamps directly onto PDF pages | `Mobile-only` |
| **Images to PDF** | Combine multiple images into a single ordered PDF document | `Mobile`, `Android TV` |
| **Merge PDFs** | Combine multiple PDF files into one unified document with reorderable inputs | `Mobile`, `Android TV` |
| **Split PDF** | Extract page ranges or split a PDF into individual page files | `Mobile`, `Android TV` |
| **Lock or Unlock PDF** | Encrypt PDFs with **256-bit AES** password protection or remove existing passwords | `Mobile`, `Android TV` |
| **PDF to Word (`.docx`)** | Convert PDF documents offline into editable `.docx` files | `Mobile`, `Android TV` |
| **Word (`.docx` / `.doc`) to PDF** | Convert Microsoft Word documents offline to PDF | `Mobile`, `Android TV` |
| **PDF to Images** | Render PDF pages into high-resolution **PNG** or **JPEG** images | `Mobile`, `Android TV` |
| **Searchable PDF (OCR)** | Run offline **Tesseract 5 OCR** to embed an invisible searchable/selectable text layer | `Mobile`, `Android TV` |
| **Watermark PDF** | Apply customizable text watermarks (**Centered**, **Tiled**, or **Corners**; configurable opacity & color) | `Mobile`, `Android TV` |
| **Crop PDF Margins** | Trim whitespace or custom margins across PDF pages | `Mobile`, `Android TV` |
| **Remove Blank Pages** | Automatically detect and strip empty scanned pages from PDFs | `Mobile`, `Android TV` |
| **Extract Images from PDF** | Pull all embedded raster images out of a PDF into a folder | `Mobile`, `Android TV` |
| **Markdown to PDF** | Render Markdown (`.md` / `.markdown` / `.txt`) with **CommonMark + GFM Tables** into formatted PDF | `Mobile`, `Android TV` |

---

## 8. Office Documents, E-Books, Text/Code Editor, Archives & Document Thumbnails

### Office Viewers & E-Book Reader
- **Presentation Viewer** (`Mobile`, `Android TV`, `All Flavours`): Opens **`.pptx`, `.pptm`, `.ppsx`, `.potx`, `.potm`, `.ppt`, `.pps`, `.pot`, `.odp`, `.fodp`, `.otp`** with slide cards, embedded images, speaker notes, and full-screen TV slideshow mode.
- **Spreadsheet Viewer** (`Mobile`, `Android TV`, `All Flavours`): Opens **`.xlsx`, `.xls`, `.csv`, `.xlsm`, `.xltx`, `.xltm`, `.xlt`, `.xlsb`** with multi-sheet tabs, pinch/D-pad zoom, and in-sheet search.
- **Word, RTF & Visio Viewing** (`Mobile`, `Android TV`, `All Flavours`): Built-in viewing for **`.docx`, `.docm`, `.dotx`, `.dotm`, `.doc`, `.dot`, `.rtf`, and `.vsdx`**.
- **EPUB 2/3 E-Book Reader** (`Mobile`, `Android TV`, `All Flavours`): Table of Contents drawer, **4 font sizes**, **4 reading themes**, **200-book reading position sync**, and hardened security with **JavaScript disabled**.

### Text & Code Viewer / Editor (`Mobile`, `Android TV`, `All Flavours`)
- **Syntax Highlighting** across **30+ languages**, dot-config dotfiles (`.env`, `.env.*`, `.npmrc`, `.editorconfig`, `.htaccess`, `.gitignore`), **M3U/M3U8** playlists, and **11 subtitle formats**.
- **Large-File & Editing Features:** Line numbers, chunked pagination for huge logs, in-file find, and **edit & atomic save-back** even to protected SAF/elevated or remote network files.

<details>
<summary><strong>All 31 Syntax-Highlighted Languages & Formats (Click to expand)</strong></summary>

| Category | Languages & Extensions |
| :--- | :--- |
| **Config & Data** | **JSON** (`.json`), **YAML** (`.yaml`, `.yml`), **TOML** (`.toml`), **Properties/INI** (`.properties`, `.ini`, `.cfg`, `.conf`), **Dotenv / Dot-configs** (`.env`, `.env.*`, `.npmrc`, `.pylintrc`, `.curlrc`, `.wgetrc`, `.gemrc`, `.s3cfg`, `.editorconfig`), **SQL** (`.sql`, `.ddl`, `.dml`, `.pks`, `.pkb`, `.fnc`, `.prc`, `.trg`, `.vw`) |
| **Markup & Web** | **XML** (`.xml`, `.xsd`, `.xsl`, `.xslt`, `.svg`, `.plist`), **HTML** (`.html`, `.htm`, `.xhtml`), **CSS/Sass/Less** (`.css`, `.scss`, `.less`, `.sass`), **Markdown** (`.md`, `.markdown`, `.mdown`, `.mdwn`), **JavaScript** (`.js`, `.mjs`, `.cjs`, `.jsx`), **TypeScript** (`.ts`, `.tsx`) |
| **JVM & Mobile** | **Kotlin** (`.kt`, `.kts`, `.ktm`), **Java** (`.java`, `.jav`, `.jsh`), **Gradle** (`.gradle`), **Swift** (`.swift`, `.swiftmodule`), **Dart** (`.dart`) |
| **Systems & Compiled** | **C** (`.c`, `.h`), **C++** (`.cpp`, `.hpp`, `.cc`, `.hh`, `.cxx`, `.hxx`, `.c++`, `.h++`, `.cp`, `.cx`), **C#** (`.cs`, `.csx`), **Go** (`.go`), **Rust** (`.rs`, `.rlib`) |
| **Scripting & DevOps** | **Python** (`.py`, `.pyw`, `.pyx`, `.pxd`, `.pyi`), **Ruby** (`.rb`, `.erb`, `.rhtml`, `.rxml`, `.rjs`, `.rake`, `.gemspec`), **PHP** (`.php`, `.phtml`, `.php3–7`, `.phps`, `.phpt`), **Lua** (`.lua`, `.wlua`), **Perl** (`.pl`, `.pm`, `.t`, `.pod`), **Shell** (`.sh`, `.bash`, `.zsh`, `.ksh`, `.csh`, `.tcsh`), **Dockerfile** (`Dockerfile`, `Containerfile`, `.dockerfile`, `.containerfile`) |
| **Media & Subtitles** | **M3U Playlist** (`.m3u`, `.m3u8`), **Subtitles** (`.srt`, `.vtt`, `.ass`, `.ssa`, `.sub`, `.lrc`, `.smi`, `.sami`, `.ttml`, `.sbv`, `.dfxp`) |

</details>

### Multi-Format Archive Manager & Built-in Browsers (`Mobile`, `Android TV`, `All Flavours`)
- **Compression:** Create **`.zip`** (with **AES-256** encryption), **`.7z`**, **`.tar`**, **`.tar.gz` / `.tgz`**, **`.tar.bz2`**, **`.tar.xz`**, **`.tar.zst`**, **`.gz`**, **`.bz2`**, **`.xz`**, and **`.zst`** archives.
- **Extraction & In-Archive Browsing:** Browse and extract all formats above **plus `.rar` (RAR1.5–RAR5, password-encrypted RARs, and multi-volume split RARs)** powered by native Go **`rardecode/v2`**.
- **In-Place Archive Operations:** Preview files inside archives without full extraction, and **add**, **move**, or **delete** entries inside writable archives with full conflict resolution.

### First-Page Document & Media Thumbnail System (`Mobile`, `Android TV`, `All Flavours`)
- Generates crisp first-page thumbnails across **7 document categories** (PDF, Word, Spreadsheets, Presentations, EPUB, Markdown/Text/Code, HTML) plus **Images, Videos, 27 Camera RAW formats, and APKs**.
- Persistent **512 px WebP** disk caches backed by **Room** databases for both **Local** and **Network** volumes, with an enforced **Vault privacy guard** (Vault thumbnails are never cached to shared storage).

---

## 9. Unified Tools Hub (40-Tool Master Catalog) & Productivity Suite

### Unified Tools Hub (`Mobile`, `Android TV`, `All Flavours`)
- **Single Launcher for All 40 Offline Tools** (**40** on Mobile; **37** TV-supported in `ToolCatalog` — excludes touch/camera-only `Document Scanner`, `Edit, Fill & Sign PDF`, and `Remove Location from Photos`).
- **Discovery & Ergonomics:** Ranked instant search by title/description/keywords, **6 category filter chips**, **Recently Used** bar, **Main Menu tool pinning**, internal multi-storage file/folder pickers (Local, SAF, Network, Cloud), inline **Save Location** + **Custom Output Filename**, and **WorkManager** background execution.
- **Synchronized Browser Integration:** Tools FAB and Floating Quick Action Bar stay synchronized across all 4 browser implementations (`FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, `NetworkBrowserFragment`) in Standalone, Tabbed, and Twin Window modes.

<details>
<summary><strong>Master 40-Tool Catalog (Click to expand)</strong></summary>

| # | Category | Tool | Input Mode | Platform |
| :-: | :--- | :--- | :--- | :--- |
| 1 | PDF | Edit, Fill & Sign PDF | Single file | `Mobile-only` |
| 2 | PDF | Images to PDF | Multi-file | `Mobile`, `Android TV` |
| 3 | PDF | Merge PDFs | Multi-file | `Mobile`, `Android TV` |
| 4 | PDF | Split PDF | Single file | `Mobile`, `Android TV` |
| 5 | PDF | Lock or Unlock PDF | Single file | `Mobile`, `Android TV` |
| 6 | PDF | PDF to Word (`.docx`) | Single file | `Mobile`, `Android TV` |
| 7 | PDF | Word (`.docx`/`.doc`) to PDF | Single file | `Mobile`, `Android TV` |
| 8 | PDF | PDF to Images | Single file | `Mobile`, `Android TV` |
| 9 | PDF | Searchable PDF (OCR) | Single file | `Mobile`, `Android TV` |
| 10 | PDF | Watermark PDF | Single file | `Mobile`, `Android TV` |
| 11 | PDF | Crop PDF Margins | Single file | `Mobile`, `Android TV` |
| 12 | PDF | Remove Blank Pages | Single file | `Mobile`, `Android TV` |
| 13 | PDF | Extract Images from PDF | Single file | `Mobile`, `Android TV` |
| 14 | PDF | Markdown to PDF | Single file | `Mobile`, `Android TV` |
| 15 | Image | Compress to Exact Size | Multi-file | `Mobile`, `Android TV` |
| 16 | Image | Resize Image | Multi-file | `Mobile`, `Android TV` |
| 17 | Image | Remove Background (AI) | Single file | `Mobile`, `Android TV` |
| 18 | Image | Convert Image Format | Multi-file | `Mobile`, `Android TV` |
| 19 | Image | Copy Text from Image (OCR) | Single file | `Mobile`, `Android TV` |
| 20 | Image | Scan QR Codes in Photos | Single file | `Mobile`, `Android TV` |
| 21 | Image | Photo Collage | Multi-file | `Mobile`, `Android TV` |
| 22 | Image | Remove Location from Photos (EXIF Suite) | Multi-file | `Mobile-only` |
| 23 | Video | Trim Video | Single file | `Mobile`, `Android TV` |
| 24 | Video | Join Videos | Multi-file | `Mobile`, `Android TV` |
| 25 | Video | Crop Video | Single file | `Mobile`, `Android TV` |
| 26 | Video | Rotate Video | Single file | `Mobile`, `Android TV` |
| 27 | Video | Remove Sound from Video | Single file | `Mobile`, `Android TV` |
| 28 | Video | Change Video Speed | Single file | `Mobile`, `Android TV` |
| 29 | Video | Video to GIF | Single file | `Mobile`, `Android TV` |
| 30 | Audio | Video to MP3 | Single file | `Mobile`, `Android TV` |
| 31 | Audio | Cut Audio | Single file | `Mobile`, `Android TV` |
| 32 | Audio | Convert Audio | Single file | `Mobile`, `Android TV` |
| 33 | Audio | Join Audio | Multi-file | `Mobile`, `Android TV` |
| 34 | Audio | Remove Silence | Single file | `Mobile`, `Android TV` |
| 35 | Audio | Speed & Pitch | Single file | `Mobile`, `Android TV` |
| 36 | Audio | Voice Cleaner & Noise Remover (RNNoise) | Single file | `Mobile`, `Android TV` |
| 37 | Utility | Document Scanner | Camera / Gallery | `Mobile-only` |
| 38 | Utility | GIF Creator | Multi-file | `Mobile`, `Android TV` |
| 39 | Utility | Storage Analyzer | Direct | `Mobile`, `Android TV` |
| 40 | Utility | Encrypted Vault | Direct | `Mobile`, `Android TV` |

</details>

### Productivity Suite
- **Smart Bookmark Hub & Offline Reader** (`Mobile-only`, `All Flavours`): System share receiver for web links, media, documents, and notes with automatic metadata scraping, custom groups, starring, offline reading, and **per-bookmark biometric lock**.
- **Built-in Notepad** (`Mobile`, `Android TV`, `All Flavours`): Quick distraction-free notes with live word/character counts, adjustable zoom, and direct **TXT** or **PDF** export.
- **Document Scanner** (`Mobile-only`, `All Flavours`): Capture multi-page documents from camera or gallery into clean PDFs saved directly to **Local**, **Network**, or **Cloud** storage.

---

## 10. Local Networking, Cloud Storage & Folder Sync

### Local Network Protocols (`Mobile`, `Android TV`, `All Flavours`)

| Protocol | Engine & Key Capabilities |
| :--- | :--- |
| **SMB2 / SMB3** | Native Go client with **Server Mode** (multi-share browsing), **1–8 parallel transfer threads**, and automatic **`/24` LAN subnet discovery** |
| **SFTP & SCP** | Password, private key (RSA/ECDSA/Ed25519), and PuTTY **`.ppk`** authentication with **SHA-256 TOFU host-key pinning** |
| **FTP / FTPES / FTPS** | Conscrypt BoringSSL TLS 1.3 transport encryption with **TOFU certificate pinning** |
| **WebDAV** | Native Go WebDAV client with automatic TLS certificate probing and custom endpoints |
| **NFS (v2 / v3 / v4)** | Native C **`libnfs`** client with **dual-phase LAN discovery** |
| **DLNA / UPnP** | Read-only media server browser and streaming client |

### Cloud & Object Storage
- **Object & Open Cloud** (`All Flavours`): **AWS S3**, **IDrive e2**, **Custom S3-compatible** endpoints (MinIO, Backblaze B2, Wasabi, Cloudflare R2, etc.), and **WebDAV Cloud** (Nextcloud, ownCloud, etc.).
- **Built-in RClone Providers (7 Registered):**
  - `All Flavours`: **Filen**, **Drime**, **Mega**, **Koofr**, **Premiumize**, **Proton Drive** (with 2FA / OTP / mailbox password support).
  - `Google Play & Amazon`: **Box** (via RClone).
- **Proprietary Cloud Drives:**
  - `Google Play & Amazon`: **Google Drive**, **Dropbox**.
  - `Google Play only`: **Microsoft OneDrive** (omitted on Amazon Appstore due to MSAL/GMS policy and omitted on FOSS).

### Basic & Advanced Folder Sync (`Mobile`, `Android TV`, `All Flavours`)
- **Basic Folder Sync:** Scheduled one-way Local → Network/Cloud backup jobs.
- **Advanced Sync:**
  - Supports **Local ↔ Network/Cloud** and **Local ↔ Local** pairs.
  - **Modes:** **Upload**, **Download**, and **Two-Way Bidirectional** with **SHA-256 state tracking**.
  - **4 Conflict Strategies:** Keep Newer, Keep Local, Keep Remote, or Keep Both.
  - **Instant Sync:** Recursive **`FileObserver`** watcher running in a foreground service with automatic **boot restart**.
  - **Granular Filters & Constraints:** Include/exclude by extension, glob pattern, file tags, min/max size, file age, and **Wi-Fi-only** enforcement.

---

## 11. Built-in File & Media Servers, Remote Control, Pairing & Sharing

| Server / Service | Default Port | Key Capabilities | Platform |
| :--- | :-: | :--- | :--- |
| **FTP Server** | `2121` | Multi-backend virtual filesystem, encrypted user profiles, brute-force lockout | `Mobile`, `Android TV` |
| **SFTP Server** | `2222` | Password + `authorized_keys` (RSA/ECDSA/Ed25519) authentication, chroot isolation | `Mobile`, `Android TV` |
| **DLNA Media Server** | `8200` | Share local folders to smart TVs, game consoles, and media players on LAN | `Mobile`, `Android TV` |
| **DLNA Media Renderer (DMR)** | `8201` | Receive cast/push media playback directly into UFM's built-in player | `Mobile`, `Android TV` |
| **HTTPS Web Remote Manage Server** | `8444` | TLS 1.2/1.3, LAN-only, PIN auth, full browser Web UI + Desktop Companion backend | `Mobile`, `Android TV` |
| **Wi-Fi Device / TV Pairing** | `8085` | 4-digit PIN, escalating brute-force lockout, TOFU cert pinning, biometric Mobile → TV settings transfer | `Mobile`, `Android TV` |

- **Premium Share** (`Mobile`, `Android TV`, `All Flavours`): Instant **QR + PIN LAN Web Share** (with on-the-fly multi-file ZIP download) and **Wireless ADB Push** to nearby Android devices.
- **Remote APK / XAPK / APKS Sideloading** (`Mobile`, `Android TV`, `Windows`, `Linux`, `All Flavours`): Push and install standard or split packages across paired devices.
- **Mobile TV Remote Control** (`Mobile-only`, `All Flavours`): Dual-transport remote supporting **Bluetooth HID** (Android 9+ / API 28+, zero software required on TV) and **ADB over Wi-Fi** (D-pad, media keys, text input, app launch).
- **ADB Terminal & On-Device Wireless Debugging Pairing** (`Mobile`, `Android TV`, `All Flavours`): Interactive ADB shell plus Shizuku-style **Direct Reply notification pairing** for Android 11+ Wireless Debugging.

---

## 12. Download Manager

### Multi-Segment HTTP / HTTPS Engine (`Mobile`, `Android TV`, `All Flavours`)
- **1–16 Parallel Connections** per download with **dynamic work-stealing** (fast segments split remaining work from slower segments) and a live per-segment progress bar.
- **Atomic `.ufmpart` Writes** with crash/low-RAM resume recovery and **Force Recheck**.
- **Traffic & Queue Control:** Live **token-bucket speed limiter**, priority queue, concurrency cap, power/charging, Wi-Fi/unmetered, and roaming constraints, plus **scheduled downloads**.
- **Automation & Power Features:** Auto-categorization by file type, **batch URL importer** and **numeric wildcard expander** (up to **500 URLs**), encrypted custom HTTP headers & cookies, and streaming **MD5 / SHA-256** checksum verification.

### Privacy-Hardened BitTorrent 2.0 / Magnet Engine (`Mobile`, `Android TV`, `All Flavours`, Android 9+ / API 28+)
- Powered by **`libtorrent4j`** with full BitTorrent v1/v2 & Magnet link support, DHT, LSD, UPnP/NAT-PMP, Protocol Encryption (PE), **selective sub-file tree** picking, and **Force Recheck**.
- **Strict Zero-Seeding Policy:** Enforces **`active_seeds = 0`** and **immediate post-download swarm ejection** upon completion, gated by a mandatory **Legal / Non-Piracy acknowledgement**.

### Link Routing & Remote TV Control
- **Opt-in Smart Link Router / System-Wide HTTP Interceptor** (`Mobile`, `Android TV`): Capture downloadable HTTP/HTTPS links from browsers and route them directly into UFM's Download Manager.
- **Remote TV Download Manager** (`Mobile-only` controller → `Android TV`; also in `Windows` & `Linux` Companions): Queue, pause, resume, monitor, and manage HTTP/HTTPS, Magnet, and `.torrent` downloads remotely on a paired Android TV.

---

## 13. Security, Privacy, Encryption & Store Flavour Matrix

### Hardware-Backed Encrypted Vault (`Mobile`, `Android TV`, `All Flavours`)
- **Cryptography:** **AndroidKeyStore** hardware-backed **AES-256-GCM** encryption paired with **PBKDF2 (260,000 iterations)** PIN derivation and a **16-character recovery code** (with automatic **60-second clipboard clear**).
- **Privacy Architecture:** Encrypted filename & metadata store, incremental **`vault_mirror`** backup support, **`FLAG_SECURE`** screenshot/recents blocking, and strict **Vault privacy guards** excluding Vault items from shared thumbnails, playback history, background task names, and settings backups.

### High-Throughput In-Place `.ufmenc` File & Folder Encryption (`Mobile`, `Android TV`, `All Flavours`)
- **Streaming Chunked AES-256-GCM:** **1 MB chunks** with unique per-chunk nonces, authenticated header AAD, and **PBKDF2 (260,000 iterations)** key derivation.
- **Zero-Temp Folder Encryption:** Single-pass streaming **zip + encrypt** for entire folders without doubling disk usage.
- **`UfmPasskeyManager`:** Optional encrypted passkey storage for recurring `.ufmenc` workflows.

### App Lock, Delete Guards & Transport Hardening
- **Mobile App Lock** (`Mobile-only`, `All Flavours`): PIN, Password, or Biometric unlock with **4 lock timeouts**, **5-attempt lockout**, **`FLAG_SECURE`**, and back-press bypass protection.
- **Protected Files Delete Guard & Protected Storage Staging** (`Mobile`, `Android TV`): Mark critical files/folders as protected against accidental deletion (including in Swipe Cleaner), with secure temporary staging & immediate cleanup when viewing protected files.
- **Transport & Privacy Hardening** (`All Flavours`):
  - **Conscrypt (BoringSSL) TLS 1.3**, **BouncyCastle 1.84**, and **Netty 4.1.136.Final**.
  - **Cleartext traffic disabled** system-wide except loopback (`127.0.0.1`), plus **TOFU certificate/host-key pinning** for SFTP/FTPS/WebDAV/Pairing.
  - **Zero hidden telemetry:** ONNX `TelemetryInitializer` stripped at build time, `android:allowBackup="false"`, Prominent Disclosures before sensitive permissions, and an **opt-in local `CrashReportManager`** (no Firebase Crashlytics SDK in any build).

### Exact 3-Flavour Comparison Matrix

| Capability | FOSS (`GitHub / F-Droid`) | Google Play (`google`) | Amazon Appstore (`amazon`) |
| :--- | :--- | :--- | :--- |
| **Application ID** | `za.kilowatch.ultimatefilemanager.foss` | `za.kilowatch.ultimatefilemanager` | `za.kilowatch.ultimatefilemanager` |
| **Core Browsing, 40 Tools, Media, Vault, Servers, Sync, Downloads** | Full | Full | Full |
| **Open Network & Cloud (SMB, SFTP, FTP/FTPS, WebDAV, NFS, DLNA, S3, 6 RClone)** | Full | Full | Full |
| **Google Drive & Dropbox** | Omitted | Included | Included |
| **Box (via RClone)** | Omitted | Included | Included |
| **Microsoft OneDrive (MSAL)** | Omitted | Included | Omitted (MSAL/GMS policy) |
| **Analytics & Crash Reporting** | Zero telemetry; opt-in local `CrashReportManager` | Opt-in Firebase Analytics (EU Consent API); opt-in local `CrashReportManager` (no Crashlytics SDK) | Zero Firebase / GMS; opt-in local `CrashReportManager` |
| **Updates & Store Integration** | Built-in GitHub release self-updater | Google Play Billing (supporter/loyalty) & Play Updates | Amazon IAP (supporter/loyalty) & Amazon Rating |

---

## 14. Elevated Access, System Integration, Widgets, Shortcuts & Notification Badges

### Elevated Access & Root (`Mobile`, `Android TV`, `All Flavours`)
- **4 Non-Root Elevated Backends** for accessing `/Android/data`, `/Android/obb`, and restricted storage:
  1. **UFM Built-in Local Wireless ADB** (Android 11+ / API 30+, zero external apps required)
  2. **Porter SDK 0.7.0**
  3. **Shizuku**
  4. **Shevery**
- **Root Access:** Passive root detection (Magisk, KernelSU, APatch, etc.) enabling full **`/` root filesystem** browsing and operations.

### Android System Integration
- **`UfmDocumentsProvider`** (`Mobile`, `Android TV`): Standard Android SAF `DocumentsProvider` exposing UFM's local, network, and cloud storage to third-party apps, system pickers, and Android TV apps.
- **Custom System Pickers & Receivers:**
  - **`SafPickerActivity`** (including **`RINGTONE_PICKER`** support).
  - Universal **`OpenWithActivity`** and **`ShareReceiverActivity`** ("Save to UFM").
  - Dedicated **`PackageInstallerActivity`** for APK / XAPK / APKS installation.
- **Favorites & Notification Badges** (`Mobile`, `Android TV`): Pin favorite folders with live new-file counter badges (**`1`–`99+`**), background periodic monitoring (**15 min / 30 min / 1 hr**), manual **"Check Now"**, and **Setup Diagnostics**.
- **Mobile Pinned Shortcuts** (`Mobile-only`): Pin any folder, file, or tool directly to the Android home screen.
- **Android TV Preview Channels** (`TV-only`): Publish curated UFM media/folder rows directly onto the Android TV / Google TV home screen.
- **3 Home Screen Widgets** (`Mobile-only`): **Smart Sort**, **Favorites / Bookmarks**, and **FTP / SFTP Server** toggle widgets.
- **3 Quick Settings Tiles** (`Mobile-only`): Instant notification-shade toggles for **FTP Server**, **SFTP Server**, and **DLNA Server**.

---

## 15. UI/UX, Customization, Accessibility, Onboarding, Backup, Android TV, 18 Languages & Desktop Companions

### Visual Styles, Themes & Accessibility
- **3 Mobile UI Styles** (`Mobile-only`): **Default**, **Glassmorphism** (real-time API 31+ backdrop blur), and **Material Design**.
- **Curated Themes & Material You:** **15 Mobile** and **4 Android TV** built-in themes, **Material You** dynamic wallpaper colors (Android 12+ / API 31+), and encrypted **`.UFMTheme` Theme & Icon Packs**.
- **Colorblind Accessibility Mode** (`Mobile`, `Android TV`): **3 color-vision deficiency palettes** (Protanopia, Deuteranopia, Tritanopia) × **3 contrast tiers**, reinforced with non-color visual cues (shapes, badges, icons).
- **Ergonomics & Readability:** **3 Font Size Scaling** levels, **6 Filename Scrolling / Display Modes** (marquee, multiline, ellipsize variants), configurable **Long-Press & Controls Timeout**, **Left-Handed FAB** (`Mobile-only`), **Long-Press Icon Tooltips** (`Mobile-only`), and full **TalkBack** screen-reader labeling.

### Icon, Tile, Toolbar & View Customization
- **App-Wide Icon Customization:** **10 icon categories** with **150+ built-in icons** plus custom user images.
- **Per-Folder Custom Icons & Badges:** Assign custom **PNG, JPG, WebP, GIF, SVG, or Windows `.ico`** icons to any folder, plus configurable default icon tints.
- **Shareable `UFMP` Tile Color Codes:** Export and import HMAC-signed color-palette codes for Main Menu tiles.
- **Toolbar & Quick Bar Customizer:** **40+ individual toolbar toggles** and a customizable **5-slot Floating Quick Action Bar**.
- **Live List / Grid View Style Customizer:** Real-time preview of card padding, thumbnail size, corner radius, and granular metadata lines (size, date, permissions, item count).
- **Start Screen Preference & Custom Storage Renaming:** Boot directly into Main Menu, Last Folder, Twin Window, or a chosen directory, and assign friendly display names to SD/USB/network volumes.

### Onboarding, Guides & Encrypted Settings Backup
- **13-Step Onboarding Wizard** and **12-Step Interactive Browser Guide** (`Mobile`, `Android TV`) walking users through permissions, storage modes, themes, and navigation.
- **Selective Encrypted Settings Backup (`.UFMConfig`) & Scheduled Auto Backup** (`Mobile`, `Android TV`):
  - Backs up **60+ preferences**, structured repositories (with **credentials & Vault secrets stripped** for safety), and base64-embedded custom icons & GLSL shaders.
  - Supports selective category restore and scheduled automatic backups.

### Native Android TV Experience (`TV-only` & `Android TV`)
- **488 dedicated `_tv.xml` layouts** engineered from the ground up for 10-foot living-room viewing.
- **3-state D-pad focus indicators** (focused, selected, pressed), remote-friendly dialogs, TV-optimized tile color/copy/import tools, and background server operation.

### 18 Supported Languages (`Mobile`, `Android TV`, `Windows`, `Linux`)

<details>
<summary><strong>All 18 Full Languages (Click to expand)</strong></summary>

| # | Language | Locale Code | # | Language | Locale Code |
| :-: | :--- | :---: | :-: | :--- | :---: |
| 1 | English | `en` | 10 | Japanese (日本語) | `ja` |
| 2 | Arabic (العربية) | `ar` | 11 | Korean (한국어) | `ko` |
| 3 | German (Deutsch) | `de` | 12 | Dutch (Nederlands) | `nl` |
| 4 | Spanish (Español) | `es` | 13 | Polish (Polski) | `pl` |
| 5 | French (Français) | `fr` | 14 | Portuguese (Português) | `pt` |
| 6 | Hindi (हिन्दी) | `hi` | 15 | Russian (Русский) | `ru` |
| 7 | Indonesian (Bahasa Indonesia) | `id` / `in` | 16 | Swedish (Svenska) | `sv` |
| 8 | Italian (Italiano) | `it` | 17 | Turkish (Türkçe) | `tr` |
| 9 | Chinese (中文) | `zh` | 18 | Ukrainian (Українська) | `uk` |

</details>

### Desktop Companion Apps (`Windows` & `Linux`)
- **Windows Companion ([`UFM-Windows/`](UFM-Windows/README.md)):**
  - Built with **Tauri + Rust + React** for native performance and tiny memory footprint.
  - **Multi-NIC Subnet UDP Broadcast Discovery** (port `8086`), 4-digit PIN pairing (port `8085`), and **HTTPS Web Remote Manage** (port `8444`) with TOFU certificate pinning.
  - Full remote file browsing, drag-and-drop upload/download, remote **APK / XAPK / APKS sideloading**, **Remote TV Download Manager** (HTTP/HTTPS, Magnet, `.torrent`), and **18-language localization**.
- **Linux Companion ([`UFM-Linux/`](UFM-Linux/README.md)):**
  - Full feature parity with the Windows Companion (**Multi-NIC UDP Discovery**, PIN pairing, remote file management, APK/XAPK sideloading, **Remote TV Download Manager**, and **18 languages**).
  - Native desktop integration including **Wayland / Hyprland / Sway / Niri** support, packaged as **AppImage**, **DEB**, **RPM**, **AUR**, and a **one-line installer** (`install.sh`), plus **experimental FreeBSD source build** support.
