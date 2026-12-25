# Specification: Tools Hub with Search Bar & Media/Document Tool Suite (Issue #98)

## Overview
Add a unified **Tools** page with an instant search bar and categorized tool grid, accessible from the Main Menu and from the File Browser, that brings together both existing UFM utilities and a comprehensive 36-tool suite spanning **PDF**, **Image**, **Video**, and **Audio** processing. All tools operate **100% offline** with open-source, pre-bundled on-device processing (no cloud uploads, no proprietary SDKs, and no post-install model downloads), delivered in phased milestones so existing and extended capabilities ship immediately while net-new categories are rolled out cleanly.

## Platform & Flavour Scope
- **Platforms:** Both Mobile (phones/tablets) and Android TV (full interactive editing on Mobile; D-pad-navigable Tools Hub and TV-friendly tools on Android TV, with touch/camera-only workflows gracefully marked or adapted on TV).
- **Store Flavours:** All — Google Play, Amazon Appstore, and FOSS (F-Droid). Zero proprietary or GMS-dependent libraries.
- **Browser Modes (if applicable):** All — Standalone, Tabbed, and Twin Window (Tools shortcut and file-context launches work consistently across local, SAF, and network/cloud browsers).

## User Stories
- As a **power user**, I want a dedicated **Tools** page with a live search bar so I can quickly find and launch any PDF, Image, Video, Audio, or file utility without hunting through menus.
- As a **mobile user**, I want to select one or more files directly from the Tools Hub (or launch a tool from my current selection in the File Browser) and save outputs to a chosen local or network folder.
- As a **privacy-conscious user**, I want every tool — including OCR, background removal, and voice noise reduction — to run completely offline on my device with zero external network calls or downloads.
- As an **Android TV user**, I want to browse, search, and run TV-compatible tools using only a D-pad remote with clear focus highlights and readable controls.
- As an **existing UFM user**, I want existing utilities (Document Scanner, GIF Creator, EXIF Tools, Image Compressor, Media Extract/Convert, etc.) surfaced alongside the new tools in one cohesive hub rather than duplicated.

## Phased Delivery Milestones
To manage scope cleanly across 36 tools plus existing utilities, implementation is organized into five sequential milestones:
- **Phase 1 — Tools Hub, Search Bar & Existing/Extended Tools:** Build the Tools page, live search bar, category filters, Main Menu tile, File Browser entry point, and wire all already-existing UFM tools plus targeted extensions of existing tools (Exact-size image compression, Multi-image to PDF, Video to MP3 / Audio format conversion, Standalone Lock/Unlock PDF).
- **Phase 2 — PDF Tool Suite:** Deliver the remaining net-new PDF tools (Edit/Fill & Sign, Merge, Split, PDF to Word, Word to PDF, PDF to Images, Searchable OCR PDF, Watermark, Crop Margins, Remove Blank Pages, Extract Images, Markdown to PDF).
- **Phase 3 — Image Tool Suite:** Deliver the remaining net-new Image tools (Remove Background, Copy Text from Image via OCR, Scan QR Codes in Photos, Photo Collage).
- **Phase 4 — Video Tool Suite:** Deliver the net-new Video tools (Trim, Join, Crop, Rotate, Remove Sound, Change Speed, Video to GIF).
- **Phase 5 — Audio Tool Suite:** Deliver the remaining net-new Audio tools (Cut Audio, Join Audio, Remove Silence, Speed & Pitch, Voice Cleaner & Background Noise Remover).

## Functional Requirements

### Tools Hub & Discovery (Phase 1)
- **FR-01 (Main Menu & File Browser Entry Points):** Add a hideable, reorderable **Tools** tile on the Main Menu and an entry point from the File Browser (synchronized across Standalone, Tabbed, and Twin Window modes) that opens the Tools Hub.
- **FR-02 (Categorized Tools Grid):** Display tools grouped into clear sections: **PDF Tools**, **Image Tools**, **Video Tools**, **Audio Tools**, and **More / Existing Utilities** (surfacing existing UFM tools such as Document Scanner, Image-to-GIF Creator, EXIF Inspector/Renamer, Video-to-MP4, Audio/Subtitle Extractor, Storage Analyzer, Checksum, and Vault where appropriate without duplicating tools already listed in the four primary categories).
- **FR-03 (Live Search Bar):** Provide a prominent search bar at the top of the Tools page that filters tools in real time by name, category, and keywords/aliases (e.g., searching "ocr", "exif", "gps", "mp3", "gif", "docx", "qr", "trim", "noise"). Include a one-tap clear button and a friendly empty state when no tools match.
- **FR-04 (Category Filter Chips):** Provide quick category filter chips (**All**, **PDF**, **Image**, **Video**, **Audio**, **Utilities**) that combine with the search query.
- **FR-05 (Unified File & Output Selection):** Launching any tool from the Tools Hub prompts the user to pick one or more compatible input files (single or multi-select depending on the tool) from local storage, SAF, or supported network locations, and lets the user choose an output folder (defaulting to the source file's folder or a sensible default) and output filename without silently overwriting existing files.
- **FR-06 (Reuse Existing Tools Without Duplication):** Tools that already exist in UFM (**Resize Image**, **Convert Image Format**, **Remove Location from Photos**, **Document Scanner**, **GIF Creator**, etc.) must open their existing workflows directly (pre-configured to the relevant mode/tab where applicable) rather than creating duplicate screens.

### PDF Tools (14 Tools)
- **FR-07 (Images to PDF — Extend Existing):** Allow selecting one or multiple images, reordering pages, choosing page size/orientation/margins and optional password protection, and saving a single multi-page PDF.
- **FR-08 (Lock or Unlock PDF — Extend Existing):** Allow encrypting an existing unprotected PDF with a user/owner password, or permanently removing password protection from an encrypted PDF after verifying the current password.
- **FR-09 (Edit, Fill & Sign PDF):** Allow viewing PDF pages, filling interactive form fields (AcroForm text, checkboxes, dropdowns), placing freehand/saved signatures, adding text annotations/dates, and saving the flattened or updated PDF.
- **FR-10 (Merge PDFs):** Allow selecting two or more PDF files, reordering them, and combining them into a single output PDF.
- **FR-11 (Split PDF):** Allow splitting a PDF by custom page ranges (e.g., `1-3, 5, 7-10`), every N pages, or extracting individual pages into separate PDF files.
- **FR-12 (PDF to Word `.docx`):** Extract text, paragraphs, and basic structure/images from a PDF into an editable `.docx` document.
- **FR-13 (Word to PDF):** Convert `.docx` (and legacy `.doc`) documents into a formatted `.pdf` file.
- **FR-14 (PDF to Images):** Render selected or all pages of a PDF to image files (PNG or JPEG) with configurable quality/DPI.
- **FR-15 (Make PDF Searchable with OCR & Save):** Run offline on-device OCR on scanned/image-based PDF pages and save a new PDF containing an invisible selectable/searchable text layer aligned with the original page images.
- **FR-16 (Watermark PDF):** Apply a customizable text or image watermark to all or selected pages with configurable opacity, rotation angle, size, and position (center, tiled, corners).
- **FR-17 (Crop PDF Margins):** Allow trimming page margins uniformly or per-edge (top/bottom/left/right) with a visual preview and applying to all or selected pages.
- **FR-18 (Remove Blank Pages):** Automatically detect blank or near-blank pages in a PDF (with an adjustable sensitivity threshold and preview of pages flagged for removal) and save a cleaned PDF.
- **FR-19 (Extract Images from PDF):** Extract all embedded raster images from a PDF into a chosen output folder in their original or standard image format.
- **FR-20 (Markdown to PDF):** Convert `.md` / Markdown files (headings, bold/italic, lists, tables, code blocks, links) into a cleanly styled multi-page PDF.

### Image Tools (8 Tools)
- **FR-21 (Compress to Exact Size — Extend Existing):** Extend existing image compression with a **Target File Size** mode (e.g., `100 KB`, `500 KB`, `1 MB`) that iteratively adjusts quality (and optionally dimensions if needed) to produce an output at or below the requested size.
- **FR-22 (Resize Image — Existing):** Wire existing batch image resize (exact width × height in pixels, with optional aspect-ratio lock) directly into the Tools Hub.
- **FR-23 (Convert Format — Existing/Extend):** Wire existing batch image format conversion (JPEG, PNG, WebP, and optionally HEIC/AVIF/JXL where supported) directly into the Tools Hub.
- **FR-24 (Remove Location from Photos — Existing):** Wire existing EXIF privacy scrubbing directly into the Tools Hub, defaulting to GPS/location removal while retaining access to full EXIF scrubbing and batch support.
- **FR-25 (Remove Background):** Automatically detect and remove the background from a photo offline on-device, outputting a transparent PNG (or solid-color replacement background) with before/after preview.
- **FR-26 (Copy Text from Image):** Run offline on-device OCR on a selected image, display the extracted text (editable/selectable), and provide one-tap Copy to Clipboard and Save as `.txt`.
- **FR-27 (Scan QR Codes in Photos):** Decode QR codes (and common 1D/2D barcodes) from an existing photo/image file, display the decoded payload with smart actions (Copy, Open URL, Share), and handle multiple codes if present.
- **FR-28 (Photo Collage):** Allow selecting multiple photos (e.g., 2–9 images), choosing a grid/layout template, adjusting spacing, border radius, background color, and aspect ratio, and exporting the collage as an image.

### Video Tools (7 Tools)
- **FR-29 (Trim Video):** Allow selecting start and end timestamps (with frame/timeline preview) and exporting the trimmed segment (supporting fast lossless cut or frame-accurate re-encode).
- **FR-30 (Join Videos):** Allow selecting two or more video files, reordering them, and concatenating them into a single output video (handling mismatched codecs/resolutions gracefully).
- **FR-31 (Crop Video):** Allow selecting a crop region (freeform or preset aspect ratios like 16:9, 9:16, 1:1, 4:3) with preview and exporting the cropped video.
- **FR-32 (Rotate Video):** Allow rotating a video by 90°, 180°, or 270° (and optional horizontal/vertical flip) and exporting the result.
- **FR-33 (Remove Sound from Video):** Strip all audio tracks from a video file losslessly (without re-encoding video) and save the muted video.
- **FR-34 (Change Video Speed):** Allow speeding up or slowing down a video (e.g., 0.25× to 4×), with an option to adjust audio pitch/speed or mute audio.
- **FR-35 (Video to GIF — Extend Existing):** Allow selecting a video, picking a start/end range, target FPS, and output width/resolution, and converting that clip into an animated GIF.

### Audio Tools (7 Tools)
- **FR-36 (Video to MP3 — Extend Existing):** Extract audio from a video file and encode it directly to `.mp3` with selectable bitrate (e.g., 128 / 192 / 256 / 320 kbps), while preserving existing lossless/AAC extraction options.
- **FR-37 (Convert Audio — Extend Existing):** Convert audio files between common formats (MP3, AAC/M4A, WAV, FLAC, OGG/Opus) with configurable bitrate/quality.
- **FR-38 (Cut Audio):** Allow selecting start and end timestamps (with waveform or timeline scrubber and playback preview) to trim or cut out a segment of an audio file.
- **FR-39 (Join Audio):** Allow selecting multiple audio files, reordering them, and merging them into a single continuous audio file.
- **FR-40 (Remove Silence):** Automatically detect and strip silent sections from an audio file with configurable silence threshold (dB) and minimum silence duration.
- **FR-41 (Speed & Pitch):** Adjust audio playback speed (tempo) and pitch independently or together, with real-time preview before exporting.
- **FR-42 (Voice Cleaner & Background Noise Remover):** Run offline on-device noise reduction / voice enhancement on an audio recording (with adjustable strength and before/after preview) to suppress background hum, hiss, and ambient noise.

### Android TV Experience
- **FR-43 (TV Tools Hub & D-Pad Navigation):** Provide a dedicated Android TV layout for the Tools Hub with full D-pad navigation across the search bar, category chips, and tool tiles. Touch-only interactive editors (such as freehand PDF signing or finger-drawn collage/crop adjustments) must either offer D-pad controls or clearly indicate on TV when a tool is optimized for mobile/touch.

## Non-Functional Requirements
- **NFR-01 (100% Offline & Pre-Bundled Open-Source Engines):** Every tool — including OCR, background removal, and voice noise removal — must run completely offline using open-source engines and pre-bundled on-device models/data. No post-install model downloads, no cloud APIs, and no proprietary/GMS SDKs (preserving full compatibility across Google Play, Amazon Appstore, and FOSS builds).
- **NFR-02 (Long-Running Operations & Cancellation):** Heavy operations (video/audio processing, multi-page PDF OCR, batch conversions) must run asynchronously in the background with a clear progress indicator, persistent notification when appropriate, and a working Cancel action that cleans up partial/temporary files.
- **NFR-03 (Memory & Large File Safety):** Large images, high-resolution videos, and multi-hundred-page PDFs must be processed via streaming or bounded-memory decoding/downsampling so the app does not crash with OutOfMemory errors.
- **NFR-04 (Non-Destructive Defaults & Media Indexing):** Tools must never overwrite original files unless the user explicitly chooses to overwrite; newly created files must be auto-suffixed on name collision and registered with the system media scanner so they appear immediately in galleries and browsers.
- **NFR-05 (UFMStandard & Android TV Focus/Readability Compliance):** All new screens, dialogs, option cards, dropdowns, and scrollable lists must conform to `UFMStandard`:
  - **TV Focused State:** Every focusable item (search bar, category chips, tool cards, buttons, dialog controls) displays the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons.
  - **TV Selected / Checked State (Unfocused):** Active category filter chips, format selectors, and toggle controls visibly highlight their active selection even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette).
  - **TV Unfocused State:** Every unfocused button and interactive control remains clearly readable with a visible frosted glass surface/outline and bright primary white text/icons — never static dark/grey text on dark glass.
- **NFR-06 (Localization):** All user-visible tool names, descriptions, search keywords, category labels, progress messages, and error messages must use translatable string resources (no hardcoded English strings).
- **NFR-07 (Settings & Tile Integration):** The Main Menu **Tools** tile must integrate with existing tile ordering, hide/show customization, custom tiles, icon customization, and settings backup/restore.

## Edge Cases & Error States
- **Encrypted / Password-Protected PDFs:** When a user opens a password-protected PDF in any PDF tool (Merge, Split, OCR, Watermark, etc.), prompt for the password before processing and show a clear error on an incorrect password rather than failing silently.
- **Corrupted or Unsupported Input Files:** Validate input files before starting work and display a clear, actionable error message (e.g., unsupported codec, zero-byte file, video with no audio stream for "Video to MP3" / "Remove Sound").
- **Target Size Unreachable (Compress to Exact Size):** If an image cannot reach the requested target size even at minimum quality without resizing, inform the user clearly and offer automatic downscaling or saving the smallest achievable result.
- **No Text / No QR Code / No Blank Pages Detected:** Show a clear, non-error informational message (e.g., "No QR code found in this photo", "No text detected", "No blank pages found") instead of producing an empty output file.
- **Insufficient Storage Space:** Check available destination space before starting large video/PDF outputs and fail gracefully with a clear message if space is insufficient, cleaning up any temporary files.
- **Network / SAF Source & Destination Files:** When working with SAF or remote/network files, stage safely to temporary local storage for processing, write the output back to the selected destination, and clean up temporary staging files on completion or cancellation.
- **Cancellation Mid-Operation:** Cancelling an in-progress job immediately halts processing, deletes any incomplete output file, and leaves source files untouched.
- **Empty Search Results:** Searching for a non-matching term displays a clear "No tools match '<query>'" state with a quick "Clear Search" action.

## Out of Scope
- Cloud-based or server-side processing of any file (all tools are strictly local/on-device).
- Downloading optional language packs or ML models at runtime from remote servers (all models/data are pre-bundled).
- Full desktop-grade word processing or complex PDF layout reflow authoring (PDF-to-Word and Word-to-PDF target clean text/image/structure conversion, not pixel-perfect DTP layout editing).
- Full multi-track non-linear video/audio timeline editing (transitions, keyframes, multi-layer audio mixing).
- Camera live-QR scanning (the requirement is specifically scanning QR codes from existing photos; live camera document scanning already exists in Document Scanner).

## Success Criteria
- [ ] **Tools Hub & Search:** Users can open the **Tools** page from both the Main Menu tile and the File Browser (Standalone, Tabbed, Twin Window), filter by category, and search across all tools by name or keyword with instant results.
- [ ] **Zero Duplication of Existing Tools:** Existing tools (Resize Image, Convert Format, Remove Location/EXIF, Document Scanner, Image GIF Creator, etc.) launch cleanly from the Tools Hub without duplicating functionality.
- [ ] **All 36 Issue #98 Tools Specified & Accounted For:** Every one of the 14 PDF, 8 Image, 7 Video, and 7 Audio tools is implemented across Phases 1–5 and accessible from the Tools Hub.
- [ ] **100% Offline & Multi-Flavour:** Every tool — including OCR, Remove Background, and Voice Cleaner — works offline in airplane mode across Google Play, Amazon Appstore, and FOSS builds with zero runtime model downloads.
- [ ] **Safe File Handling:** Outputs never silently overwrite source files, cancelled jobs clean up temp files, and invalid/encrypted/empty inputs show clear user-facing errors.
- [ ] **Android TV Compliance:** On Android TV, the Tools Hub and all TV-enabled tool screens/dialogs pass full D-pad navigation checks, displaying the standard yellow focus highlight with dark text when focused, visible accent-bordered selected/checked states when unfocused, and readable frosted-glass unfocused buttons with crisp white text (respecting Colorblind Palette).
