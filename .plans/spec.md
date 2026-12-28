# Specification: Tools Suite Full Audit, Defect Remediation & Per-Tool Verification

## Overview
Perform a comprehensive end-to-end audit, remediation, and verification pass across **every single feature** under the **Tools** section (**40 tools total**: 14 PDF Tools, 8 Image Tools, 7 Video Tools, 7 Audio Tools, and 4 surfaced UFM Utilities) plus the shared Tools Hub, file staging, save destination, completion flow, and release-build reliability. Real-world testing has already exposed silent no-op defects (such as **Change Video Speed** saving normal-speed video and **Watermark PDF** failing to visibly add a watermark), and a full audit uncovered critical functional, data-loss, rendering, DSP, release-crash, and Android TV usability bugs across all categories. Every tool must be fixed so it produces verified, accurate output and confirmed working via repeatable automated and/or on-device functional tests—with each tool tracked as an individual task during `/tasks`.

## Platform & Flavour Scope
- **Platforms:** Both **Mobile** (phones & tablets) and **Android TV** (full D-pad navigation, focus/selected/unfocused readability compliance, and clear handling for touch/camera-only tools).
- **Store Flavours:** **All** — Google Play, Amazon Appstore, and FOSS (F-Droid). Zero runtime downloads, zero proprietary SDKs, and **zero third-party telemetry initializers** (strict 100% offline compliance across all variants).
- **Browser Modes (if applicable):** All — **Standalone**, **Tabbed**, and **Twin Window** (Tools Hub entry points and preselected files from Local, SAF, and Network/Cloud browsers).

## User Stories
- As a **UFM user**, I want every tool listed in the Tools Hub (PDF, Image, Video, Audio, and Utilities) to reliably produce the exact expected output—never silently saving an unchanged, corrupted, empty, sideways, or missing file—so I can trust the suite for daily file work.
- As a **UFM user**, I want **Change Video Speed** to genuinely speed up or slow down playback (and optionally keep audio in sync at the matching speed) and **Watermark PDF** to render a clearly visible, properly positioned watermark across every page of any PDF.
- As a **privacy-conscious user**, I want **Remove Location from Photos** to never overwrite my original photos when I choose "Save cleaned copies", to actually strip all GPS/location metadata (including XMP), and to guarantee all offline AI tools run with zero background telemetry.
- As a **release-build user**, I want offline AI tools (**Remove Background**, **OCR**, **Voice Cleaner**) and media tools to run reliably in minified production builds without crashing.
- As an **Android TV user**, I want every TV-supported tool screen, option button, toggle, slider, filename input, and completion dialog to be smoothly navigable with a D-pad remote, clearly showing focused, selected/checked, and unfocused states.

## Functional Requirements

### A. Cross-Cutting Tools Hub, Staging, Save Location & Release Reliability
- **FR-01 (100% Offline & Zero Telemetry):** Every tool—including OCR, background removal, and voice cleaning—must run strictly offline with zero third-party telemetry initializers or network startup calls across Google, Amazon, and FOSS builds.
- **FR-02 (Release Build & ABI Reliability):** All tools (including offline AI/ML, OCR, PDF, and native audio/video engines) must work in minified/obfuscated release builds without reflection or native-callback crashes. If a device ABI lacks native media engine support, the user must receive a clear unsupported-architecture message rather than a misleading *"Unsupported or unreadable file"* error.
- **FR-03 (Safe Non-Destructive File Handling & Cleanup):**
  - Outputs saved to Local, SAF, or Network/Cloud destinations must never silently overwrite existing files unless the user explicitly confirms overwrite; name collisions must be auto-suffixed consistently across all destination types.
  - Temporary files created when staging SAF or Network/Cloud inputs (including unified file picker downloads) and partial outputs from failed or cancelled jobs must always be cleaned up.
  - Output filenames must be safely sanitized (removing invalid filesystem/control characters, trailing dots/spaces, and enforcing filesystem length limits) and cross-mount renames must succeed reliably.
  - Newly created local/SAF outputs must be registered with both the system media scanner and UFM's internal file index.
  - Free-space validation must prevent running large exports into full storage, and unwritable default folders must fall back cleanly to a writable location.
- **FR-04 (Accurate Success/Failure Reporting & Zero-Output Protection):** No tool may display the "Completed!" dialog if zero pages, zero video frames, zero audio frames, or an empty/unplayable output file was produced. Errors must communicate the real cause (e.g., wrong password, unsupported codec, no audio track, unreachable target size, insufficient space) instead of generic misleading messages.
- **FR-05 (Completion Dialog & Navigation):** The shared tool completion dialog must allow opening the created file directly (for single outputs), opening the destination folder **without trapping navigation inside the subfolder** (allowing upward navigation to parent folders), and opening Network/Cloud output folders when saved remotely.
- **FR-06 (Consistent Preselection, Multi-File Hygiene & Browser Entry Points):**
  - Single-file tools launched with multiple preselected files must not display unused extra files or wastefully stage files they will ignore.
  - Network/Cloud browser selection entry points (Standalone, Tabbed, Twin Window) must forward selected files to the Tools Hub consistently with local browsers, and launching Tools Hub from selection mode must exit selection mode cleanly.
  - Tools Hub search must preserve relevance ranking (rather than burying exact title matches under weaker matches in earlier categories) and clarify when an active category filter is hiding search matches.
  - Picker launches from Tools must not overwrite the user's saved "last browsed location", and Paired TV root must not allow selecting an unwriteable empty root path.
- **FR-07 (Keyboard / Edge-to-Edge Input Accessibility):** All tool screens with text inputs (custom output filename, passwords, watermark text, timestamps, dimensions, page ranges) must adjust cleanly when the on-screen keyboard opens so active inputs are never obscured.
- **FR-08 (Encrypted PDF Handling Across All PDF Tools):** Any PDF tool opened on a password-protected PDF must prompt for the password before processing and clearly report an incorrect password rather than crashing or failing silently.

---

### B. PDF Tools (14 Tools — Each Individually Verified)
- **FR-09 (`pdf_edit_sign` — Edit, Fill & Sign PDF):**
  - Render pages cleanly without race conditions on rapid page switching, handle encrypted PDFs, support interactive AcroForm fields where present, allow readable text/date placement and cropped transparent signature placement aligned to the page's visible coordinate space (respecting CropBox, origin offset, and page rotation), and display a clear touch-required notice on Android TV.
- **FR-10 (`pdf_images_to_pdf` — Images to PDF):**
  - Decode all advertised image formats (including HEIC/HEIF, AVIF, JXL, WebP, PNG, JPEG, BMP) with full EXIF orientation handling (including WebP/PNG and mirrored tags), composite transparent images onto a white background (never black), produce cleanly proportioned pages (standard page sizing/margins or fit-to-page rather than giant raw pixel point sizes), and allow removing/reordering selected images.
- **FR-11 (`pdf_merge` — Merge PDFs):**
  - Merge 2+ PDFs cleanly without exhausting RAM on large documents, handle password-protected inputs, support cancellation mid-operation, and let users remove or reorder queued PDFs before merging.
- **FR-12 (`pdf_split` — Split PDF):**
  - Display the selected PDF's total page count, validate custom page ranges and every-N splits (with a clear default or "every page" option when inputs are empty), preserve page boxes/resources cleanly in split outputs, handle encrypted PDFs, and support cancellation.
- **FR-13 (`pdf_lock_unlock` — Lock or Unlock PDF):**
  - Encrypt unprotected PDFs with verified 256-bit AES protection, detect and clearly report when attempting to lock an already-encrypted PDF or unlock an unencrypted PDF, and distinguish wrong passwords from unreadable/corrupt files or storage write failures.
- **FR-14 (`pdf_to_word` — PDF to Word `.docx`):**
  - Extract PDF text into a strictly valid `.docx` file that opens without XML errors in Microsoft Word, Google Docs, and LibreOffice (stripping illegal XML control characters and including standard OOXML structure), handle encrypted PDFs, and warn clearly if a PDF contains no extractable text (e.g., scanned image-only PDF) instead of silently writing an empty document.
- **FR-15 (`word_to_pdf` — Word to PDF):**
  - Convert `.docx` and legacy `.doc` files into readable multi-page PDFs that preserve paragraph breaks, line breaks, tabs, basic table cell separation, headings/emphasis, common punctuation (smart quotes, dashes, bullets, ellipsis) and Unicode text cleanly without dropping characters to blank spaces or overflowing right page margins.
- **FR-16 (`pdf_to_images` — PDF to Images):**
  - Render pages to PNG or JPEG without aspect-ratio distortion on tall/wide pages (proportional max-dimension clamping), provide format/quality or scale options, handle encrypted PDFs, and support cancellation with cleanup of partial outputs.
- **FR-17 (`pdf_ocr_searchable` — Make PDF Searchable with OCR):**
  - Render pages proportionally, run reliable offline OCR (with atomic OCR data initialization and clear error vs. no-text reporting), align the invisible searchable text layer accurately to visible text even on rotated or non-zero-origin/CropBox pages, handle encrypted PDFs, and inform the user if no recognizable text was found.
- **FR-18 (`pdf_watermark` — Watermark PDF — Reported Broken):**
  - Visibly stamp the user's watermark text onto every page of the output PDF so it is clearly readable on standard documents, large image-based PDFs, rotated pages (90°/180°/270°), and pages with non-zero origins or CropBoxes.
  - Scale font size proportionally to page dimensions, compute true centered/rotated coordinates so text never clips off-page, provide visible configurable controls (text, opacity, rotation/style such as diagonal centered vs. tiled, color/darkness), handle encrypted PDFs, and verify visually/programmatically that the watermark appears in rendered output pages.
- **FR-19 (`pdf_crop_margins` — Crop PDF Margins):**
  - Validate margin inputs (rejecting zero/negative/excessive values with clear feedback), crop page margins accurately (respecting page rotation and CropBox/MediaBox bounds) with uniform or per-edge controls, and handle encrypted PDFs.
- **FR-20 (`pdf_remove_blank` — Remove Blank Pages):**
  - Detect blank/near-blank pages accurately with adjustable sensitivity and clear feedback on how many pages were flagged/removed, abort cleanly when cancelled mid-scan, inform the user if no blank pages or *all* pages are blank (never silently outputting a blank page as "cleaned"), and handle encrypted PDFs.
- **FR-21 (`pdf_extract_images` — Extract Images from PDF):**
  - Recursively extract embedded raster images from both top-level page resources and nested Form XObjects, avoid extracting duplicate copies of repeated shared images, preserve sensible formats without unnecessary bloat, and handle encrypted PDFs.
- **FR-22 (`markdown_to_pdf` — Markdown to PDF):**
  - Render headings, paragraphs, hard line breaks, bullet lists (with real visible bullets—not stripped spaces), ordered lists, block quotes, code blocks, inline formatting/links, and **GFM tables** cleanly to multi-page PDF with accurate font-width word wrapping and preserved punctuation/Unicode characters.

---

### C. Image Tools (8 Tools — Each Individually Verified)
- **FR-23 (`img_exact_size` — Compress to Exact Size):**
  - Produce valid output matching the chosen format and extension (never writing JPEG bytes into a `.png` file; if PNG cannot use lossy quality compression, handle via conversion notice/downscaling cleanly), matte transparent pixels onto white when encoding to JPEG, decode all advertised input formats (including HEIC/AVIF/JXL) safely without high-MP OOM crashes, validate target size input (supporting decimals like `0.5 MB` and clear KB/MB unit indication), warn clearly when target size is unreachable or input is already smaller, fix `"$bytes B"` formatting, avoid silent overwrites, and fix Online Storage & SMB Server Mode uploads.
- **FR-24 (`img_resize` — Resize Image):**
  - Validate width/height inputs (rejecting blank-both and `0`/negative values instead of crashing or silently no-oping; supporting single-dimension entry to auto-compute the other dimension proportionally), offer clear aspect-ratio lock vs. exact-dimensions behavior, show current image dimensions, use appropriate `_resized` naming without forced unnecessary quality degradation, decode all advertised formats with full EXIF orientation, and fix Online Storage & SMB Server Mode uploads.
- **FR-25 (`img_remove_bg` — Remove Background):**
  - Run reliably in both debug and minified release builds, apply EXIF orientation before preview/inference/export so portrait photos are upright, clear stale cutout results and hide Save whenever a new source image is selected, re-composite preview immediately when switching Transparent/White/Black background modes (with a transparency checkerboard preview), handle all advertised formats safely, fix degenerate mask normalization and existing-alpha preservation, and cancel in-flight jobs cleanly on exit.
- **FR-26 (`img_convert` — Convert Image Format):**
  - Decode all advertised input formats (JPEG, PNG, WebP, BMP, HEIC/HEIF, AVIF, JXL) safely without OOM, composite transparency onto white when converting to JPEG, disable irrelevant quality sliders for lossless PNG, use accurate naming (`_converted` or target extension without silent overwrite) and accurate size comparison reporting (avoiding misleading negative "% saved" or literal `"$bytes B"`), and fix Online Storage & SMB Server Mode uploads.
- **FR-27 (`img_ocr_copy_text` — Copy Text from Image):**
  - Apply EXIF orientation before OCR so portrait document photos are read upright, initialize OCR data atomically with full integrity verification, catch and report initialization/runtime errors cleanly (never crashing or falsely claiming *"No text detected"* on engine errors), decode all advertised image formats, support cancellation cleanly, and provide feedback when Copy/Save is tapped with empty text.
- **FR-28 (`img_qr_scan` — Scan QR Codes in Photos):**
  - Reliably decode standard QR codes, transparent-background PNG QR codes (composited on white), inverted dark-mode QR codes, multi-code photos, and rotated/portrait 1D & 2D barcodes (respecting EXIF orientation and 90° rotation fallback), avoid overly destructive downsampling on high-MP photos, decode all advertised image formats, show a loading indicator during scanning, clear stale results on new picks/errors, handle case-insensitive URLs (`HTTPS://`, `www.`) and common QR payloads safely without crashes.
- **FR-29 (`img_collage` — Photo Collage):**
  - Apply EXIF orientation before cropping and drawing so portrait photos render upright with proper aspect ratios, compute uniform outer margins and interior gutters (fixing double-wide inner gutters), provide multiple layout templates for all supported counts (2–9 photos) with visible layout name and photo count plus ability to remove/clear/reorder photos, decode all advertised formats (warning instead of leaving silent white holes), show progress while saving, and debounce TV slider updates.
- **FR-30 (`img_remove_location` — Remove Location from Photos):**
  - **Fix critical data-loss bug:** Selecting *"Save cleaned copies (_cleaned)"* must create new `_cleaned` copies and NEVER overwrite originals in-place; selecting *"Save to custom folder"* without a valid folder selected must block and prompt rather than overwriting originals; custom folder picker must handle both Local and Network/Cloud destinations.
  - When launched with 0 preselected files and the user picks SAF or Network photos, cleaned outputs must be published back to a persistent destination (never modified only inside a temporary cache directory deleted on exit).
  - Strip **all** GPS tags (including destination coordinates, satellites, DOP, status, positioning error) AND location/GPS data inside XMP metadata, support or accurately classify HEIC/AVIF/JXL/BMP (never mislabeling them as "RAW"), notify MediaScanner & UFM index, report single-photo failures clearly, handle Android TV cleanly (dedicated TV layout or graceful unsupported handling), and avoid uncaught crashes when opening map links without a browser.

---

### D. Video Tools (7 Tools — Each Individually Verified)
- **FR-31 (`vid_trim` — Trim Video):**
  - Validate start/end timestamps against video duration (rejecting `start >= end` or `start >= duration` and displaying file duration), preserve clean decoding from the start of the trimmed clip (no dropped leading IDR keyframe causing green/frozen frames), maintain A/V sync across streams (unified timestamp rebasing, proper B-frame DTS handling, non-zero `start_time` offset handling), handle non-MP4 input codecs cleanly, exclude embedded cover art, write `+faststart` MP4s, and verify output has >0 valid frames.
- **FR-32 (`vid_join` — Join Videos):**
  - Reliably concatenate 2+ video clips—including clips with differing codecs, resolutions, frame rates, orientations, SPS/PPS parameters, or mixed audio/silent tracks—without corruption, A/V desync, frozen timestamp gaps, or silently skipping failed clips; provide UI to reorder and remove selected clips before joining.
- **FR-33 (`vid_crop` — Crop Video):**
  - Preserve source frame timing / CFR / VFR sync (never hardcoding 30 fps `frame_pts++` that slows 60 fps clips to 0.5× or breaks A/V sync), auto-apply input rotation metadata before cropping so portrait phone videos are cropped on the right axis and exported upright, flush decoder and filtergraph at EOF, handle hardware encoder alignment/buffer drain reliably, and transcode non-MP4 audio cleanly.
- **FR-34 (`vid_rotate` — Rotate Video):**
  - Respect and compose existing video rotation metadata so portrait smartphone videos rotate accurately by the user's requested angle/flip (never producing 0° or sideways results), fix the contradictory `"270° CCW"` label so label and rotation direction match, preserve source frame timing & A/V sync, and flush decoder/filtergraph cleanly at EOF.
- **FR-35 (`vid_remove_audio` — Remove Sound from Video):**
  - Cleanly strip all audio tracks from any supported video format (including non-MP4 codecs like WebM/WMV/FLV/AVI via compatible container or transcode fallback), preserve video rotation and B-frame timestamps cleanly, exclude cover art, write `+faststart`, and verify non-empty valid video output.
- **FR-36 (`vid_speed` — Change Video Speed — Reported Broken):**
  - **Fix critical no-op bug:** Output video must genuinely play at the selected speed multiplier (`0.25×`, `0.5×`, `1.5×`, `2.0×`, `4.0×` — matching the advertised `0.25× – 4×` range) with correspondingly scaled output duration and valid frame timestamps/FPS (never discarding `setpts` timestamps with hardcoded sequential 30 fps PTS).
  - When *"Mute audio"* is unchecked, audio must be speed-adjusted to match video speed (e.g., via chained tempo processing) so audio and video remain synchronized and equal in duration; when muted, audio tracks are omitted cleanly.
  - Preserve upright orientation on portrait phone videos (handling rotation metadata), flush all frames at EOF, and give clear TV toggle feedback on *"Mute audio"*.
- **FR-37 (`vid_to_gif` — Video to GIF):**
  - Stop reading/decoding immediately after `end_sec` (never decoding the rest of a long video after the clip ends), validate `start`/`end` and enforce a sensible duration guard, generate high-quality animated GIFs using an adaptive color palette (never rigid 3:3:2 fixed quantization), maintain accurate target FPS timing without cumulative speed drift, apply rotation metadata so portrait videos export upright, handle non-zero `start_time` and delayed pixel format discovery, and verify >0 frames written.

---

### E. Audio Tools (7 Tools — Each Individually Verified)
- **FR-38 (`aud_video_to_mp3` — Video to MP3):**
  - Extract audio from supported video files into valid MP3 files with clean headers (no unpopulated zeroed VBR/Xing placeholder frame at byte 0), full decoder/resampler EOF flushing so no audio tail is lost, bitrate selection available on **both Mobile and Android TV**, explicit mode detection (not localized title comparison), and zero-frame false-success protection.
- **FR-39 (`aud_cut` — Cut Audio):**
  - Cut audio accurately to requested start and end timestamps (removing the 0.5 s early-start video hack), handle audio files with embedded album cover art (`MP3`, `M4A`, `FLAC`, `OGG`, `WAV`) without failing or corrupting the file, validate `start`/`end` against audio duration (displaying track duration), handle missing packet timestamps and FLAC metadata cleanly, and reject empty/0-packet outputs.
- **FR-40 (`aud_convert` — Convert Audio):**
  - Reliably convert audio (and video audio tracks) to MP3, AAC/M4A (including non-standard input sample rates and `+faststart`), WAV, FLAC (without truncating up to 105 ms of tail samples), and OGG/Opus (fixing broken Opus format setup or ensuring every advertised format works cleanly), flush decoder/resampler/FIFO tails completely, disable bitrate selector for lossless WAV/FLAC, add TV bitrate controls, and show accurate error messages (never *"This video has no audio track"* on failed audio conversions).
- **FR-41 (`aud_join` — Join Audio):**
  - Concatenate 2+ audio tracks across differing formats, sample rates, and channel layouts seamlessly with full per-track decoder/resampler/FIFO flushing (no splice cutoffs), fail clearly if any input track cannot be decoded (never silently skipping broken tracks and reporting success), write `+faststart`, and allow removing/reordering tracks in the UI.
- **FR-42 (`aud_remove_silence` — Remove Silence):**
  - Strip both **leading** and **interior/trailing** silence cleanly using intuitive threshold (and min-duration) controls, flush decoder/filtergraph/resampler/FIFO at EOF so the final ≥0.5 s of real speech is never chopped off, and inform the user clearly (instead of saving an empty 0-second file and reporting "Done!") if the entire track falls below the silence threshold.
- **FR-43 (`aud_speed_pitch` — Speed & Pitch):**
  - Accurately adjust speed (`0.5× – 2.0×`) and pitch (`-12 to +12` semitones) independently across **all input sample rates** (including standard 48 kHz Android recordings, 16 kHz voice memos, 22.05 kHz, 44.1 kHz, and 96 kHz files—never assuming 44.1 kHz), support the full combined `0.25× – 4.0×` tempo compensation range (never silently cancelling speed changes at extreme pitch/speed combinations), flush filtergraph/FIFO tails at EOF, and ensure Android TV D-pad slider increments can cleanly reach `1.00×`.
- **FR-44 (`aud_voice_cleaner` — Voice Cleaner & Noise Remover):**
  - Suppress background noise cleanly at **every strength setting (0–100%, including default 85%)** by time-aligning the dry signal with the neural denoiser's frame latency so partial wet/dry mixes never introduce metallic comb-filtering or 10 ms slapback echo; clamp output samples to prevent clipping; flush all decoder/resampler/denoiser/FIFO tails at EOF; preserve stereo where appropriate or clearly inform the user when extracting cleaned audio from a video input.

---

### F. Existing UFM Utilities Surfaced in Tools Hub (4 Tools — Each Individually Verified)
- **FR-45 (`util_scanner` — Document Scanner):**
  - Launch cleanly on Mobile; on Android TV, hide or present a clear camera/TV-unsupported message (never flashing *"No pages scanned yet"* and exiting abruptly). Ensure network save supports all configured providers, sanitize user-entered filenames, and route header Back through unsaved-pages confirmation.
- **FR-46 (`util_gif_creator` — GIF Creator):**
  - Fix Network/Cloud output saving (replacing the stubbed upload and mismatched share ID type so remote saves actually upload and clean up temp files), support adding more images when launched with 0 or 1 preselected photo (preventing a dead-end screen and duplicate list helpers), handle all advertised image formats cleanly, and clean up temp files on error.
- **FR-47 (`util_analyzer` — Storage Analyzer):**
  - Confirm clean launch and return navigation from Tools Hub on Mobile and Android TV, and display the proper Storage Analyzer icon in the Tools Hub catalog.
- **FR-48 (`util_vault` — Vault):**
  - Confirm clean launch and return navigation from Tools Hub on Mobile and Android TV, and preserve unlock state / prevent abrupt job cancellation across device orientation changes while keeping vault security intact.

---

### G. Android TV D-Pad Focus, Selected/Checked & Unfocused Readability
- **FR-49 (Full Android TV UI Compliance Across All Tool Screens):**
  - **Focused State:** Every focusable control across Tools Hub and all TV-supported tool screens (buttons, option pills, checkboxes/toggles, sliders, text fields, filename field, dialogs) must display the standard yellow focus highlight (respecting Colorblind Palette) with high-contrast dark text/icons.
  - **Selected / Checked State (Unfocused & Focused Feedback):** Active category filters, format/preset selectors, and toggle buttons (e.g., *"Mute audio"*, Lock/Unlock, background color) must visibly indicate active selection both when unfocused (accent-tinted surface + 2dp accent border + white text) AND give unmistakable feedback when toggled while focused (e.g., explicit ON/OFF or check indicator).
  - **Unfocused State:** Every unfocused button and control must remain clearly readable with frosted glass surface/outline and bright white text/icons.
  - **Focus Flow:** Opening any TV tool screen must place initial focus on a primary interactive control (not Back or auto-opening the keyboard); starting an operation that disables the primary button must transfer focus cleanly to the Cancel button; horizontal option rows must wrap or scroll cleanly without clipping translated labels.

## Non-Functional Requirements
- **NFR-01 (Per-Tool Verification Standard):** Every single one of the **40 tools** (14 PDF, 8 Image, 7 Video, 7 Audio, 4 Utilities) must be individually tested and confirmed working by verifying **real output content** (not just `file.exists() && length > 0`): e.g., verifying sped-up video duration/PTS actually changes, verifying watermarked PDF rendered pixels visibly contain the watermark, verifying EXIF/XMP GPS tags are removed without modifying originals on copy mode, verifying audio pitch/speed duration & frequency on 48 kHz inputs, verifying RNNoise impulse alignment, verifying `.docx` XML validity, etc.
- **NFR-02 (1-to-1 Task Granularity for `/tasks`):** When decomposed during `/tasks`, each tool (or tightly scoped verification/remediation unit per tool) must have its own dedicated, independently checkable task so progress and verification status across all 40 tools are 100% transparent and suitable for parallel multi-agent execution.
- **NFR-03 (Memory & Crash Safety):** No tool may crash with `OutOfMemoryError`, uncaught `ArithmeticException`, `ActivityNotFoundException`, `NoClassDefFoundError`, or `NoSuchMethodError` across standard test inputs, large photos/PDFs, or minified release builds.
- **NFR-04 (Localization & Translation Cleanup):** All new or modified user-facing strings must be translatable resources (no hardcoded English in tool helpers/errors); any modified English string key must have stale translations removed and new strings verified via translation sync.
- **NFR-05 (R8 Optimization Preservation):** Release keep rules added for OCR/ONNX/PDF engines must be surgical (no blanket wildcards) to preserve >80% R8 shrinking, obfuscation, and optimization scores.

## Edge Cases & Error States
- **Password-protected / corrupted PDFs** across all 14 PDF tools (prompt for password, report wrong password clearly, never crash).
- **Portrait smartphone photos & videos** (EXIF `ROTATE_90`/`270`/mirrored tags and video `DISPLAYMATRIX` 90°/270° rotation metadata) across Image, PDF, and Video tools.
- **Non-44.1 kHz audio recordings** (48 kHz phone videos/Opus, 16 kHz voice memos, 96 kHz FLAC) and **audio files with embedded album cover art** across Audio tools.
- **Non-30 fps and VFR videos** (24 fps, 25 fps, 60 fps, VFR smartphone footage) and **non-MP4 containers** (`.mkv`, `.webm`, `.mov`, `.ts`, `.avi`, `.wmv`, `.flv`) across Video tools.
- **Modern image formats & transparency** (transparent PNG/WebP -> JPEG/PDF/QR; HEIC/HEIF/AVIF/JXL inputs; high-MP 48–108 MP camera photos).
- **Boundary & invalid numeric inputs** (`0×0` resize, blank width/height, `start >= end`, `start > duration`, `0 KB` target size, empty page range, 100% silent audio, all-blank PDF).
- **SAF and Network/Cloud sources & destinations** (file staging cleanup, collision-safe remote naming, Online Storage & SMB Server Mode path handling, Paired TV root guard).
- **Mid-operation cancellation & rotation** (immediate stop, zero orphaned partial output files, preserved state where appropriate).

## Out of Scope
- Adding brand-new tools beyond the 40 already cataloged in the Tools Hub.
- Cloud-based or server-side processing, or downloading additional OCR language packs / ML models from the internet at runtime.
- Full desktop-grade DTP PDF layout editing or multi-track timeline video editing with transitions/keyframes.
- Rebuilding native FFmpeg/LAME/RNNoise toolchains for desktop x86/x86_64 unless explicitly scoped during `/plan` (at minimum, x86/x86_64 must report a clear unsupported-architecture message rather than a misleading file error).

## Success Criteria
- [ ] **Zero Telemetry & Clean Release Builds:** Minified release builds pass with zero R8 crashes on OCR, Background Remover, PDF, Video, and Audio tools, zero third-party telemetry ContentProviders merged, and >80% R8 optimization scores preserved.
- [ ] **Shared Tools Infrastructure Verified:** File staging cleanup (including unified network picker cache), collision-safe Local/SAF/Network saving, completion dialog ("Open File" + non-trapping "Open Folder" + Network folder open), IME keyboard insets, and browser entry points all pass verification.
- [ ] **All 14 PDF Tools Confirmed Working:** `pdf_edit_sign`, `pdf_images_to_pdf`, `pdf_merge`, `pdf_split`, `pdf_lock_unlock`, `pdf_to_word`, `word_to_pdf`, `pdf_to_images`, `pdf_ocr_searchable`, **`pdf_watermark` (visibly verified on rendered pages)**, `pdf_crop_margins`, `pdf_remove_blank`, `pdf_extract_images`, and `markdown_to_pdf` each produce verified valid outputs.
- [ ] **All 8 Image Tools Confirmed Working:** `img_exact_size`, `img_resize`, `img_remove_bg`, `img_convert`, `img_ocr_copy_text`, `img_qr_scan`, `img_collage`, and **`img_remove_location` (zero data loss on copy mode, full GPS+XMP strip)** each produce verified valid outputs.
- [ ] **All 7 Video Tools Confirmed Working:** `vid_trim`, `vid_join`, `vid_crop`, `vid_rotate`, `vid_remove_audio`, **`vid_speed` (verified duration/PTS change + synced audio option)**, and `vid_to_gif` each produce verified playable outputs.
- [ ] **All 7 Audio Tools Confirmed Working:** `aud_video_to_mp3`, `aud_cut`, `aud_convert`, `aud_join`, `aud_remove_silence`, `aud_speed_pitch`, and `aud_voice_cleaner` each produce verified distortion-free, non-truncated outputs.
- [ ] **All 4 Surfaced Utilities Confirmed Working:** `util_scanner`, `util_gif_creator` (including real network upload), `util_analyzer`, and `util_vault` each work cleanly from the Tools Hub on their supported platforms.
- [ ] **Android TV Compliance Verified:** All TV-enabled tool screens and dialogs satisfy Focused (yellow + dark text), Selected/Checked (accent border + white text, plus clear focused toggle feedback), and Unfocused (readable frosted glass + white text) standards across Colorblind Palettes.
- [ ] **Per-Tool Task Coverage:** Ready to be planned (`/plan`), clarified (`/clarify`), and decomposed into individual per-tool tasks in `/tasks` for parallel multi-agent execution.


---

## Technical Audit Findings & Exact Fix Blueprint (Ready for `/plan`, `/tasks`, `/implement`)

> Preserved directly from the exhaustive codebase audit so subsequent sessions can immediately plan, decompose into per-tool tasks, and implement fixes without re-auditing.

### 1. Build, Manifest, R8 & Privacy Fixes
1. **Strip ONNX Runtime Telemetry ContentProvider (`app/src/main/AndroidManifest.xml`):**
   - `onnxruntime-android:1.32.0` merges `ai.onnxruntime.TelemetryInitializer` (`${applicationId}.onnxruntime_telemetry_initializer`), running `HttpClient` init on the main thread before `UfmApplication.onCreate()`.
   - **Fix:** Add `<provider android:name="ai.onnxruntime.TelemetryInitializer" android:authorities="${applicationId}.onnxruntime_telemetry_initializer" tools:node="remove" />` in `app/src/main/AndroidManifest.xml`.
2. **Fix Release Build R8 Crashes for ONNX Runtime & Tesseract (`app/proguard-rules.pro`):**
   - `libonnxruntime4j_jni.so` performs JNI `FindClass` + constructor/method lookups on 13 classes with zero keep rules: `ai.onnxruntime.MapInfo`, `NodeInfo`, `OnnxMap`, `OnnxModelMetadata`, `OnnxSequence`, `OnnxSparseTensor`, `OnnxTensor`, `OnnxValue`, `OrtException`, `SequenceInfo`, `TensorInfo`, `ValueInfo`, and `OrtSession$SessionOptions$EpContextDataReadCallbackRegistration`.
   - `tesseract4android:4.9.0` has no consumer `proguard.txt` (though `onProgressValues` has `@Keep`, native methods and JNI signatures should be guarded).
   - **Fix (surgical, no blanket wildcards):**
     - Add surgical `-keep` rules for the 13 specific `ai.onnxruntime.*` JNI classes and their `<init>` / native methods (`-keepclasseswithmembernames` for `native <methods>`).
     - Add surgical `-keepclassmembers` for `com.googlecode.tesseract.android.TessBaseAPI { void onProgressValues(int,int,int,int,int,int,int,int,int); native <methods>; }` and `-keepclasseswithmembernames` for `com.googlecode.tesseract.android.**` / `com.googlecode.leptonica.android.**` native methods.
     - Replace blanket `-keep class com.tom_roush.pdfbox.** { *; }` (`app/proguard-rules.pro:303`) with surgical keeps (relying on `pdfbox-android`'s bundled consumer rules) to preserve >80% R8 scores.
3. **Keyboard / IME Edge-to-Edge Fixes (`app/src/main/AndroidManifest.xml:1399-1445` + all 12 Tool Activities):**
   - Add `android:windowSoftInputMode="adjustResize"` to all 11 tool activities (`PdfLockUnlockActivity`, `PdfEditSignActivity`, `PdfMergeSplitActivity`, `PdfPageToolsActivity`, `BackgroundRemoverActivity`, `ImageOcrActivity`, `PhotoQrScannerActivity`, `PhotoCollageActivity`, `VideoToolsActivity`, `AudioConvertActivity`, `AudioToolsActivity`).
   - Update `WindowInsetsCompat` listeners to apply `WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()` bottom padding so the soft keyboard never covers `edtOutputName`, password fields, watermark text, or range inputs on SDK 35–37.
4. **x86 / x86_64 Unsupported Native Engine Messaging (`VideoToolsActivity.kt:268-271`, `AudioConvertActivity.kt:183-186`, `AudioToolsActivity.kt:238-241`):**
   - `CMakeLists.txt:42` only builds `ffmpeg_jni`, `mp3lame`, `rnnoise` for `arm64-v8a` / `armeabi-v7a`. When `!FFmpegMediaHelper.isAvailable()`, show a dedicated localized `"Media engine is not supported on this CPU architecture"` message instead of `R.string.tool_error_invalid_file`.
5. **ONNX Model Heap Optimization (`BackgroundRemoverEngine.kt:35`):**
   - Extract `assets/models/u2netp.onnx` (4.57 MB) atomically once to `filesDir/models/u2netp.onnx` (temp file + atomic rename + size check) and call `env.createSession(modelFile.absolutePath, opts)` instead of loading a 4.57 MB `ByteArray` into JVM heap on every init.

---

### 2. Shared Tools Infrastructure & Tools Hub Fixes
1. **Network/Cloud Upload Overwrite & Double-Buffering (`ToolFileStagingHelper.kt:315-324, 378-395`):**
   - List target directory entries before uploading to `ToolOutputDestination.Network` and apply `uniqueFileName(...)` so existing remote files are never silently overwritten.
   - Use `uploadStream(...)` where supported (S3, OneDrive, Dropbox, Google Drive, RClone) instead of `openOutputStream(...)` to avoid buffering a second full temp copy in `cacheDir`.
2. **Unified Picker Network Cache Leak (`NetworkBrowserActivity.kt:8128-8131, 8183-8187`, `ToolFileStagingHelper.kt:94-99`):**
   - Sanitize `file.name` and use `uniqueFile(...)` when downloading into `cacheDir/unified_picker/`.
   - Mark files originating inside `cacheDir/unified_picker/` as temp-staged or prune `cacheDir/unified_picker/` on tool session completion / app startup so large picked network videos don't leak cache forever.
3. **Completion Dialog Navigation & Actions (`ToolPickerHelper.kt:150, 190-231`, `dialog_tool_complete*.xml`):**
   - Add an **"Open File"** primary/secondary button when a single output file was produced (launching UFM's standard `FileViewerRouter` / viewer opener).
   - Fix **"Open Folder"** for Local outputs: resolve true storage root via `IndexingRepository.resolveStorageForPath(localDirToOpen)` for `EXTRA_MOUNT_PATH` (instead of setting both `EXTRA_MOUNT_PATH` and `EXTRA_INITIAL_PATH` to `localDirToOpen`, which traps the user in the subfolder) and pass `EXTRA_FOCUS_PATH` to highlight the new output.
   - Support **"Open Folder"** for `ToolOutputDestination.Network` by launching `NetworkBrowserActivity` with `(shareId, remotePath)`.
   - Set explicit TV dialog window width (`650dp`) after `dialog.show()`, and add TV focus stroke selector to `tilOutputName` / `edtOutputName` in `include_tool_save_location_tv.xml:65-88`.
4. **Indexing, Storage & Filename Hardening (`ToolFileStagingHelper.kt:75-142, 241-296, 410-472`, `ToolOutputDestination.kt:68-127`):**
   - Call `UfmApplication.indexingRepository.notifyFileCreatedOrModified(...)` after publishing local/SAF outputs.
   - Check `ufmToolsDir.canWrite()` in `defaultOutputDirectory()` (`line 139-142`) before returning `Downloads/UFM Tools`, falling back to `getExternalFilesDir(DIRECTORY_DOCUMENTS)`.
   - Strip ASCII control chars (`\u0000-\u001F`), trailing dots/spaces, and clamp UTF-8 filename length <= 255 bytes.
   - In `applyCustomPrefixToOutputs` (`line 444`), fall back to copy + delete when `file.renameTo(target)` returns `false` across mount points.
   - Delete partial target files in `publishOutputFiles` if `copyTo` fails/cancels; call `hasEnoughSpace()` before large video/PDF exports; replace hardcoded English strings (`ToolPickerHelper.kt:119,167,183`, `ToolFileStagingHelper.kt:259,304,364,389-390`) with string resources.
5. **Picker Last-Location & Paired TV Root Guards (`LastLocationManager.kt:209-214, 269-275`, `NetworkBrowserActivity.kt:865-870, 2147-2197`):**
   - Fix `"EXTRA_PICKER_MODE"` -> `"extra_picker_mode"` and add `EXTRA_TOOL_DEST_PICKER` in `LastLocationManager`.
   - Include `isToolDestPicker` (and scanner/viewer dest pickers) in `isAnyPicker` inside `NetworkBrowserActivity.recordCurrentLocation()`.
   - Hide `fabPaste` ("Save Here") at empty root for `ShareType.TV` in `NetworkBrowserActivity.showUseFolderFab()`.
6. **Tools Hub UX & Browser Entry Points (`ToolsHubActivity.kt`, `NetworkBrowserActivity.kt:3082-3084, 3347-3351`, `NetworkBrowserFragment.kt:1555-1557, 1836-1840`, `FileBrowserActivity.kt`, `FileBrowserFragment.kt`, `ToolCatalog.kt:489`):**
   - Forward selected file paths (`EXTRA_PRESELECTED_PATHS`) from `NetworkBrowserActivity` and `NetworkBrowserFragment` into `ToolsHubActivity`, and exit selection mode in all 4 browsers upon launch.
   - Preserve `ToolSearchEngine` relevance ranking when `currentQuery.isNotBlank()` (flat relevance-sorted list instead of re-bucketing by category) and note active category filter in the empty state.
   - Request initial TV focus on `btnTvCatAll` in `ToolsHubActivity.onCreate()` (preventing `edtSearch` IME popup / `btnBack` focus) and avoid resetting TV focus on `onResume()` when list unchanged.
   - Fix `UTIL_ANALYZER` icon in `ToolCatalog.kt:489` (`ic_tools_hub` -> `ic_analyzer`).
   - Either wire `ToolOperationWorker` cleanly (fixing static map leaks, `ForegroundServiceStartNotAllowedException`, positive notification ID clamping, SAF-safe media scan, temp cleanup) or remove dead code if not used.

---

### 3. PDF Tools Exact Fixes (All 14 Tools)
- **Shared PDF Fixes (`PdfPageToolsActivity.kt`, `PdfMergeSplitActivity.kt`, `PdfEditSignActivity.kt`, `PdfLockUnlockActivity.kt`, `PdfToolboxEngine.kt`):**
  - Add a shared UFMStandard encrypted-PDF password prompt helper: when `PDDocument.load(file)` throws `InvalidPasswordException`, prompt the user for the password, validate it, and pass `password` into all `PdfToolboxEngine` methods (and `PdfEditSignActivity`/`PdfMergeSplitActivity`).
  - For single-file tools in `PdfPageToolsActivity` (all except `PDF_IMAGES_TO_PDF`) and `PdfMergeSplitActivity` (`MODE_SPLIT`), clamp `EXTRA_PRESELECTED_PATHS` to `.firstOrNull()` and label picker button `"Choose File"` (singular).
  - Delete partial `outFile` in `catch` blocks; transfer TV focus to `btnCancelOp` when `btnProcess` disables.
  - Replace `sanitizeWinAnsi` (`PdfToolboxEngine.kt:61-65`) with a proper Unicode/punctuation normalizer (mapping curly quotes `“”‘’`, dashes `—–`, bullet `•`, ellipsis `…` to WinAnsi-safe equivalents or embedding a bundled TrueType Unicode font via `PDType0Font.load` so non-Latin scripts and punctuation render accurately) and replace approximate char-count line wrapping in `renderStyledLinesToPdf` with true `font.getStringWidth(str) / 1000f * fontSize` measurement.

1. **`pdf_edit_sign` (`PdfEditSignActivity.kt`, `SignaturePadView.kt`):**
   - Crop empty transparent margins in `SignaturePadView.exportBitmap()` (scan bounding box of drawn strokes).
   - Assign `renderCurrentPage()` coroutine to `previewJob` (cancelling stale page renders to prevent out-of-order bitmaps/leaks).
   - Add encrypted PDF password prompt (decrypting to temp file for `PdfRenderer` + loading with password in PDFBox).
   - Detect interactive AcroForm fields (`doc.documentCatalog.acroForm?.fields`) and provide form-filling UI when present.
   - Allow user-selectable placement/position & size (or tap-to-place on preview) for text/date annotation and signature, respecting `page.cropBox`, `lowerLeftX/Y`, and `page.rotation`.
   - Show clear touch-optimized notice on Android TV.
2. **`pdf_images_to_pdf` (`PdfPageToolsActivity.kt`, `PdfConverter.kt:238-416`):**
   - Use unified image decoder supporting RAW, JXL, HEIC/HEIF, AVIF (via `ImageDecoder` / `HeifCoder`), and AndroidX `ExifInterface` (including mirrored orientations).
   - Composite alpha bitmaps onto `Color.WHITE` before `JPEGFactory.createFromImage` (eliminates black backgrounds on transparent PNG/WebP).
   - Scale pages to standard A4/Letter/Fit-to-Image dimensions in PDF points (e.g., 595×842 pt with margin) instead of raw 2000×1500 pt pixel boxes.
   - Add UI controls to reorder/remove images and set optional password protection.
3. **`pdf_merge` (`PdfMergeSplitActivity.kt`, `PdfToolboxEngine.kt:68-85`):**
   - Pass `MemoryUsageSetting.setupTempFileOnly()` to `merger.mergeDocuments(...)` to avoid OOM on large PDFs.
   - Add `btnCancelOp` + cancellation support, encrypted PDF password handling, and UI to remove/reorder queued PDFs.
4. **`pdf_split` (`PdfMergeSplitActivity.kt`, `PdfToolboxEngine.kt:88-120`, `PdfPageRangeParser.kt`):**
   - Display total page count immediately after picking a PDF; default empty range/every-N to `"1 page per PDF"` (or show clear validation error before launching work).
   - Use `PDFSplitter` or deep-copy page cloning preserving `cropBox`/resources cleanly; add cancel button and encrypted PDF password handling; clamp preselected paths to 1 file.
5. **`pdf_lock_unlock` (`PdfLockUnlockActivity.kt`, `PdfConverter.kt:299-340`):**
   - Return structured result/exception distinguishing: already encrypted (on Lock), not encrypted (on Unlock -> show `"This PDF is not password-protected"` instead of creating a redundant `_unlocked.pdf`), wrong password (`InvalidPasswordException`), and IO/corrupt file errors.
6. **`pdf_to_word` (`PdfToolboxEngine.kt:361-409`):**
   - Strip illegal XML 1.0 control characters (`[\u0000-\u0008\u000B\u000C\u000E-\u001F]`) inside `xmlEscape()` so Word/LibreOffice/Google Docs never reject the `.docx`.
   - Add standard `word/_rels/document.xml.rels` and minimal `word/styles.xml` parts.
   - Warn clearly if extracted text is empty (e.g. scanned PDF — suggest using Searchable OCR PDF).
7. **`word_to_pdf` (`PdfToolboxEngine.kt:412-456`):**
   - Enhance `.docx` XML parser to handle `<w:br/>` (newline), `<w:tab/>` (spaces), `<w:tc>` (table cell separator `" | "` or tabular layout), `<w:pStyle>` headings, and `<w:b/>` bold runs; detect misnamed `.doc`/`.docx` magic bytes (`PK` ZIP header vs OLE2) gracefully.
   - Preserve smart punctuation/Unicode and wrap lines using real PDFBox font width measurement.
8. **`pdf_to_images` (`PdfPageToolsActivity.kt`, `PdfToolboxEngine.kt:123-169`):**
   - Fix proportional clamping (`val s = minOf(scale, 3200f / maxOf(page.width, page.height))` so tall/wide pages are never stretched/squished).
   - Expose PNG/JPEG format & scale/DPI options; handle encrypted PDFs; delete partial outputs on cancel.
9. **`pdf_ocr_searchable` (`PdfToolboxEngine.kt:555-621`, `OfflineOcrEngine.kt`):**
   - Fix proportional bitmap scaling (`minOf(2.0f, 2400f / maxOf(rPage.width, rPage.height))`).
   - Account for `pdPage.cropBox`, `lowerLeftX`/`lowerLeftY`, and `pdPage.rotation` (0/90/180/270) via proper PDF `Matrix` transform when placing invisible OCR text so text boxes align with rendered pixels on rotated scans.
   - Report distinct OCR engine failure vs. 0 words detected; handle encrypted PDFs.
10. **`pdf_watermark` (`PdfPageToolsActivity.kt`, `PdfToolboxEngine.kt:172-215`) — USER-REPORTED BUG:**
    - Compute visible box from `page.cropBox ?: page.mediaBox` (including `box.lowerLeftX` and `box.lowerLeftY`) and account for `page.rotation` (0°/90°/180°/270°).
    - Scale font size dynamically to page size (e.g. `minOf(visibleW, visibleH) * 0.08f`, scaled down further if text width exceeds 80% of page diagonal) instead of hardcoded `48f`.
    - Center rotated text accurately around `(cx, cy)` using `Matrix.getTranslateInstance(cx, cy)` * `Matrix.getRotateInstance(rad, 0f, 0f)` * `Matrix.getTranslateInstance(-textW / 2f, -fontSize / 3f)` (instead of broken `cx - textW / 3f`).
    - Use a clearly visible default darkness & opacity (e.g. dark gray `(80, 80, 80)` or user-selectable Gray/Red/Black/Blue at default `0.35–0.45f` opacity), wrap stream with `cs.saveGraphicsState()` / `cs.restoreGraphicsState()` + `AppendMode.APPEND, true, true` and verify `gs.alphaSourceFlag = false` + `gs.blendMode = BlendMode.NORMAL`, and expose UI controls for **Opacity**, **Position (Centered Diagonal / Tiled / Corners)**, and **Color**.
    - Verify via automated test rendering the saved PDF and asserting watermark pixels are visibly present on standard, large-dimension, rotated, and cropped PDFs.
11. **`pdf_crop_margins` (`PdfPageToolsActivity.kt`, `PdfToolboxEngine.kt:218-246`):**
    - Validate numeric margin input (reject `<= 0` or `>= min(width, height)/2` with clear message instead of silently falling back to `36f` or clamping to 36pt square); allow uniform or per-edge (Top/Bottom/Left/Right) margins; update `cropBox`, `mediaBox`, `trimBox`, `bleedBox` cleanly respecting rotation; handle encrypted PDFs.
12. **`pdf_remove_blank` (`PdfPageToolsActivity.kt:247-255`, `PdfToolboxEngine.kt:249-310`):**
    - Check `cancelFlag.get()` after `detectBlankPages` before calling `removePages`.
    - If `blanks.size == totalPages`, inform the user all pages are blank instead of silently writing a 1-page blank PDF.
    - Add sensitivity slider/preset and report exact count of removed blank pages (e.g., `"Removed 3 blank pages"`).
13. **`pdf_extract_images` (`PdfToolboxEngine.kt:313-358`):**
    - Recursively traverse `PDFormXObject` nested resources (`xObj is PDFormXObject -> scan(xObj.resources)`) with a visited `COSBase` identity set to avoid infinite loops AND deduplicate shared images across pages.
    - Preserve original JPEG stream bytes directly (`DCTDecode`) when appropriate instead of bloating 5–10× via lossless PNG re-encoding.
14. **`markdown_to_pdf` (`PdfToolboxEngine.kt:459-552`):**
    - Visit `TableBlock` / `TableHead` / `TableBody` / `TableRow` / `TableCell` from `TablesExtension` so Markdown tables actually render!
    - Handle `HardLineBreak` (newline), `ThematicBreak` (horizontal rule), `StrongEmphasis`/`Emphasis`/`Link` (inline styling & URL display), and replace `•` (`U+2022`) with WinAnsi/Unicode-safe bullet rendering (never stripped to space!).
    - Use real font-width wrapping in `renderStyledLinesToPdf`.

---

### 4. Image Tools Exact Fixes (All 8 Tools)
- **Shared Image Decoder Helper:** Create/use a single EXIF-aware, OOM-safe bounded decoder supporting `DngDecodeHelper` (RAW), `JxlCoder` (JXL), `HeifCoder`/`ImageDecoder` (HEIC/HEIF/AVIF on all APIs), and `BitmapFactory`, using `androidx.exifinterface.media.ExifInterface` (handling rotations 90/180/270 AND horizontal/vertical flips).
- **Shared `ImageCompressActivity.kt` Fixes (Tools #1, #2, #4):**
  - Fix `resolveShareById()` (`lines 783-791`) to also query `OnlineStorageRepository` and route uploads through `ToolFileStagingHelper` / full cloud client support (fixing silent drop of Online Storage outputs).
  - Fix SMB Server Mode path stripping (`lines 800-804`) by stripping `segments[0]` from `netPath` before calling `SmbShareClient.openOutputStream`, and remove duplicate `ShareType.WEBDAV` branch (`lines 824-827`).
  - Cap max decode dimension safely when resizing is unchecked (preventing 48–108 MP `OutOfMemoryError` crashes) and catch `OutOfMemoryError` gracefully.
  - Restrict internal picker extensions (`line 289`) to actually decodable formats (not all 66 `FileViewerRouter.IMAGE_EXTENSIONS`), handle null `EXTRA_FILE_PATHS` by launching picker, and keep file list UI consistent + allow adding/removing files.
  - Composite alpha onto `Color.WHITE` before JPEG encoding; use `uniqueFile()` to prevent silent overwrites; fix `formatSize()` (`line 774`) for `< 1024 B` (never printing literal `"$bytes B"`); remove duplicate `dialog.show()` (`line 648` vs `744`); set mode-appropriate Activity title & button text; fix TV focus styling on format chips, checkboxes, SeekBar, and hint colors (`activity_image_compress_tv.xml`).

1. **`img_exact_size` (`ImageCompressActivity.kt:463-596`, `TargetSizeCalculator.kt`):**
   - Never write JPEG bytes into a `.png` file: if PNG is selected in Exact Size mode, either switch output extension to `.jpg` with `compress_exact_size_png_note` notice OR perform PNG downscaling cleanly so extension always matches file bytes.
   - Allow decimal target sizes (`inputType="numberDecimal"`), explicitly label KB vs MB toggle, validate `targetBytes > 0` with overflow guard (no silent fallback to 85% slider!), surface `compress_exact_size_unreachable` when `!metTarget`, skip re-inflation when source is already `<= targetBytes`, and ignore `seekQuality.progress < 1` guard while in Exact Size mode.
2. **`img_resize` (`ImageCompressActivity.kt:431-545, 768-778`):**
   - Validate width/height: reject blank-both or `<= 0` inputs with clear inline error (eliminates silent no-op and `0×0` `ArithmeticException: / by zero` in `calculateInSampleSize`).
   - Support entering only Width OR only Height (auto-calculating the other proportionally), add an explicit "Lock aspect ratio" toggle (unchecked = exact pixel dimensions), display source image dimensions, and use `_resized` filename suffix.
3. **`img_remove_bg` (`BackgroundRemoverActivity.kt`, `BackgroundRemoverEngine.kt`):**
   - Apply R8 keep rules for the 13 JNI `ai.onnxruntime.*` classes + extract `u2netp.onnx` once to `filesDir`.
   - Use EXIF-aware unified decoder (`BackgroundRemoverActivity.kt:269-277`).
   - On picking a new file (`lines 54-65, 151-162`), clear/recycle `resultBitmap`, hide `btnSave`, and cache the alpha mask (`FloatArray`/`Bitmap`) so switching Transparent/White/Black re-composites immediately without re-running ONNX (with a checkerboard background behind `imgPreview`).
   - Fix degenerate matte normalization (`BackgroundRemoverEngine.kt:85-124`): clamp raw sigmoid `[0..1]` with gentle contrast stretch only when dynamic range is non-degenerate (avoiding amplifying pure background noise or zeroing uniform foreground), preserve existing input alpha (`finalAlpha = (maskAlpha * srcAlpha) / 255`), track/cancel `removalJob` in `onDestroy()`, and handle `OutOfMemoryError`.
4. **`img_convert` (`ImageCompressActivity.kt:480-595`):**
   - Use unified decoder (JXL/AVIF/HEIC/RAW/BitmapFactory), composite transparency onto white for JPEG, disable quality slider when PNG is selected, use `_converted` suffix (collision-safe via `uniqueFile`), and display accurate before/after sizes without misleading `"-1100% saved"` on lossless conversions.
5. **`img_ocr_copy_text` (`ImageOcrActivity.kt`, `OfflineOcrEngine.kt`):**
   - Use EXIF-aware unified decoder (`ImageOcrActivity.kt:225-233`) so portrait photos are upright before Tesseract.
   - Make `OfflineOcrEngine.ensureTessData()` atomic (copy to `.tmp`, verify exact asset size / >= 4 MB, rename to `eng.traineddata`), move `ensureTessData()` & `TessBaseAPI()` inside `try/catch`, return sealed result (`Success(text)` / `Empty` / `Error(cause)`) so init/native errors never silently show `"No text detected"`, call `tess.stop()` on cancellation, recycle bitmap in `finally`, and show toast when Copy/Save tapped with empty text.
6. **`img_qr_scan` (`PhotoQrScannerActivity.kt`, `activity_photo_qr_scanner*.xml`):**
   - Use EXIF-aware unified decoder with less destructive max dimension (`2400px` or fallback full-res pass if first decode fails).
   - Composite bitmap onto `Color.WHITE` before extracting `RGBLuminanceSource` pixels (fixes transparent PNG QR codes!).
   - Add `DecodeHintType.ALSO_INVERTED to true` (fixes dark-mode/inverted QR codes!).
   - Add 90°-rotated pixel buffer fallback pass (fixes vertical/portrait 1D barcodes since `RGBLuminanceSource.isRotateSupported() == false`) and `GlobalHistogramBinarizer` multi-barcode attempt.
   - Add `ProgressBar`, clear previous preview/result on new pick/failure, keep `lastDecodedValues` updates on `Dispatchers.Main`, do case-insensitive URL/URI scheme matching (`https://`, `http://`, `www.`, `mailto:`, `tel:`, `geo:`), and toast on `ActivityNotFoundException`.
7. **`img_collage` (`PhotoCollageActivity.kt`, `CollageLayoutTemplates.kt`, `activity_photo_collage*.xml`):**
   - Use EXIF-aware unified decoder (`PhotoCollageActivity.kt:294-301`); warn user if any selected photo fails to decode instead of silent white hole.
   - Fix spacing math (`lines 258-265`): apply outer border `pad` + interior half-gap `pad / 2f` (or exact edge-aware inset) so outer and inner gutters match visually.
   - Add 2+ layout templates for counts 5, 7, and 9 in `CollageLayoutTemplates.kt:59-92`, display active template name & photo count, add Remove/Clear/Reorder controls, add `ProgressBar` for 2048×2048 export, guard `centerCropRect` with `.coerceAtLeast(1)`, debounce TV `SeekBar` preview renders + check `isActive`, and add TV SeekBar focus styling/value labels.
8. **`img_remove_location` (`ExifToolsActivity.kt`, `ExifPrivacyManager.kt`, `ExifRenameResolver.kt`):**
   - **CRITICAL DATA-LOSS FIX (`ExifToolsActivity.kt:445-465`, `ExifPrivacyManager.kt:423-441`):** Pass an explicit destination mode enum (`OVERWRITE_IN_PLACE` / `SAVE_COPY_SAME_DIR` / `SAVE_TO_CUSTOM_DIR`) instead of overloaded `outputDir == null`. Never overwrite in-place when `rbDestCopy` is selected or when `rbDestFolder` has no folder chosen (prompt user to choose a folder instead).
   - **CRITICAL SAF/NETWORK FIX (`ExifToolsActivity.kt:71-95, 158-167, 406-411`):** Retain original `ToolOutputDestination` / source paths when picking SAF/Network photos and publish cleaned outputs via `ToolFileStagingHelper.publishOutputFiles(...)` (supporting Local, SAF, and Network/Cloud custom folders) instead of editing files inside `pickerTempDir` that gets wiped in `onDestroy()`.
   - Expand `GPS_ATTRIBUTES` (`ExifPrivacyManager.kt:85-108`) with all remaining GPS tags (`GPS_DEST_*`, `GPS_SATELLITES`, `GPS_STATUS`, `GPS_MEASURE_MODE`, `GPS_DOP`, `GPS_DIFFERENTIAL`, `GPS_H_POSITIONING_ERROR`) AND strip GPS/location blocks from `ExifInterface.TAG_XMP` (or clear `TAG_XMP` on full wipe / scrub GPS XML tags on GPS-only).
   - Distinguish unsupported writable formats (HEIC/AVIF/JXL/BMP) from RAW files with accurate messaging (or convert/re-encode cleanly where requested); notify `MediaScannerConnection` & `indexingRepository`; show error toasts when single-photo clean fails; wrap `btnViewMap` fallback in `try/catch`; fix `ExifThumbAdapter` ViewHolder recycling race; add TV layout (`activity_exif_tools_tv.xml`) or handle TV launch gracefully.

---

### 5. Video Tools Exact Fixes (All 7 Tools — `VideoToolsActivity.kt` + `ffmpeg_jni.c`)
- **Shared Video Pipeline Fixes (`ffmpeg_jni.c`, `VideoToolsActivity.kt`, `activity_video_tools*.xml`):**
  - Clamp `EXTRA_PRESELECTED_PATHS` to `.firstOrNull()` for all 6 single-file tools; display probed video metadata (duration, resolution, FPS, hasAudio); label picker button singular on single-file tools; check `ToolFileStagingHelper.hasEnoughSpace()`; delete partial `outFile` in `catch` blocks.
  - Count written video/audio packets in ALL 4 native C functions (`nativeTrimMedia`, `nativeJoinVideos`, `nativeTransformVideo`, `nativeVideoToGif`) and return `JNI_FALSE` if 0 video frames/packets were written (no false-success empty MP4/GIF!).
  - Always use `write_header_faststart()` for MP4 outputs; return specific error codes/messages instead of masking everything as `tool_error_invalid_file`.
  - **Fix `nativeTransformVideo` core engine (`ffmpeg_jni.c:1805-2032`)** (shared by `vid_crop`, `vid_rotate`, `vid_speed`):
    1. **Auto-apply input `AV_PKT_DATA_DISPLAYMATRIX` rotation** (reading via `av_display_rotation_get` from `in_v->codecpar->coded_side_data`) by prepending `transpose`/`hflip,vflip` before user filter so portrait smartphone videos are always upright in filter space!
    2. **Preserve real frame timestamps (NEVER `yuv_f->pts = frame_pts++` at hardcoded 30 fps!)**: compute target `fps` from `av_guess_frame_rate(in_ctx, in_v, NULL)` (clamped e.g. `<= 60` fps, normalized via `fps=` filter when speed changes or VFR), initialize `buffer` filter *after* decoding frame 0 (so `pix_fmt` is never `AV_PIX_FMT_NONE`), propagate `sample_aspect_ratio`, and rescale real `filt_f->pts` from `av_buffersink_get_time_base(sink_ctx)` to `enc_ctx->time_base` (ensuring strictly monotonic PTS).
    3. **Flush `dec_ctx` (`avcodec_send_packet(dec_ctx, NULL)`) and `src_ctx` (`av_buffersrc_add_frame_flags(src_ctx, NULL, 0)`) at EOF** before flushing `enc_ctx`.
    4. **Properly drain `avcodec_receive_packet` on `AVERROR(EAGAIN)`** when sending frames to `h264_mediacodec`, negotiate `NV12`/`YUV420P`, align dimensions cleanly, and transcode non-MP4 audio (or apply `atempo` audio filtergraph when speed != 1.0 and `!mute_audio`).
  - **TV UI Fixes (`activity_video_tools_tv.xml`, `VideoToolsActivity.kt`):** Set initial focus on `btnPickFiles`, move focus to `btnCancelOp` when `btnProcess` disables, make `layoutTvOptions` horizontally scrollable or wrapped so presets never clip, and update `chkMuteAudio` text/icon explicitly (e.g. `"Mute audio: ON"` / `"OFF"`) so TV focus feedback is unmistakable.

1. **`vid_trim` (`ffmpeg_jni.c:1566-1689`, `VideoToolsActivity.kt:304-312`):**
   - Validate `start >= 0`, `end > start`, `start < duration` in Kotlin (and reset range fields in `resetToolState()`).
   - Account for `in_ctx->start_time` in seeking and timestamp comparisons; exclude `AV_DISPOSITION_ATTACHED_PIC` streams; require first emitted video packet to have `AV_PKT_FLAG_KEY` (or re-encode cleanly when accurate cut / non-MP4 codec is required); rebase ALL streams using ONE unified `common_base_ts` (in common timebase) so A/V never desyncs; preserve monotonic B-frame DTS without clamping to 0; check `av_interleaved_write_frame` return code; use `write_header_faststart()`.
2. **`vid_join` (`ffmpeg_jni.c:1693-1802`, `VideoToolsActivity.kt:71-73, 318-322`):**
   - Inspect all input clips first: only use lossless stream-copy when ALL clips match codec, extradata/SPS-PPS, resolution, rotation, pixel format, and audio presence/params; otherwise transcode & normalize all clips (resolution, SAR, upright rotation, frame rate, 44.1 kHz stereo AAC audio — inserting silence for silent clips!) into a clean unified output.
   - Normalize each clip's `start_time`, sync `pts_offset = max(v_end, a_end)` at clip boundaries, fail clearly if any clip fails to open/stage (never silently skipping!), update progress within clips, and add UI to reorder/remove/clear clips.
3. **`vid_crop` (`VideoToolsActivity.kt:323-333`, `ffmpeg_jni.c:1805-2032`):**
   - Automatically fixed by the `nativeTransformVideo` core overhaul (auto-rotate displaymatrix BEFORE `crop=...`, real PTS/FPS preservation, EOF decoder/filter flush, `EAGAIN` drain, non-MP4 audio transcode, `even` crop dimensions).
4. **`vid_rotate` (`VideoToolsActivity.kt:334-344`, `strings.xml:8225`, `ffmpeg_jni.c:1805-2032`):**
   - Automatically fixed by `nativeTransformVideo` auto-applying existing `DISPLAYMATRIX` before applying user rotation (`transpose=1`, `hflip,vflip`, `transpose=2`, `hflip`) + real PTS/FPS + EOF flush.
   - Fix contradictory string `vid_rot_270` (`strings.xml:8225`): change `"270° CCW"` to `"270° CW"` (or `"90° CCW"`) matching `transpose=2` (and remove stale translations per String Updates Rule!).
5. **`vid_remove_audio` (`VideoToolsActivity.kt:313-317`, `ffmpeg_jni.c:1566-1689`):**
   - Exclude `AV_DISPOSITION_ATTACHED_PIC`, fix B-frame DTS rebasing and non-zero `start_time`, use `write_header_faststart()`, check `packets_written > 0`, and fall back to compatible container/transcode when input video codec isn't MP4-compatible (e.g., WMV/VP6/older AVI).
6. **`vid_speed` (`VideoToolsActivity.kt:197-209, 345-361`, `ffmpeg_jni.c:1805-2032`) — USER-REPORTED BUG:**
   - **Root cause fix:** Stop overwriting `yuv_f->pts = frame_pts++` in `nativeTransformVideo`! Apply `setpts=(1/speed)*PTS,fps=<target_fps>` with real rescaled `filt_f->pts` so 2× genuinely halves duration & doubles speed, 0.5× doubles duration & halves speed, 4× quarters duration & quadruples speed, etc.
   - **Audio sync fix:** When `!muteAudioOnSpeed`, run audio through an `abuffer -> atempo=... -> abuffersink` filtergraph (chaining `atempo=0.5,atempo=0.5` for `0.25×` and `atempo=2.0,atempo=2.0` for `4.0×`) encoded to AAC instead of raw 1.0× stream-copy!
   - Add missing `0.25×` preset (matching `"0.25× – 4×"` description) and fix TV `chkMuteAudio` focused toggle text feedback.
   - Verify via automated test that 2× output duration is ~50% of input duration (and 0.5× is ~200%) with valid video+audio playback.
7. **`vid_to_gif` (`ffmpeg_jni.c:2035-2165`, `VideoToolsActivity.kt:362-372`):**
   - Fix line `2118`: change `continue;` to `break;` (and break out of outer `av_read_frame` loop!) when `sec > end_sec` so it stops immediately instead of decoding the entire remaining video!
   - Replace fixed `AV_PIX_FMT_RGB8` with FFmpeg `libavfilter` two-pass or `split[s0][s1];[s0]palettegen[p];[s1][p]paletteuse` (both `ff_vf_palettegen` and `ff_vf_paletteuse` are already compiled in `libavfilter.so`!) combined with `fps=<fps>,scale=<width>:-1:flags=lanczos` + input `DISPLAYMATRIX` auto-rotation — this simultaneously fixes **color quality**, **cumulative FPS timing drift** (`next_t = sec + step`), **portrait rotation**, and **delayed `pix_fmt`**!
   - Validate `start`/`end`, enforce a safe max GIF clip cap (e.g., 60 s or warn), subtract `in_ctx->start_time`, flush `dec_ctx` at EOF, and require `frames_written > 0`.

---

### 6. Audio Tools Exact Fixes (All 7 Tools — `AudioConvertActivity.kt`, `AudioToolsActivity.kt`, `ffmpeg_jni.c`)
- **Shared Audio Pipeline Fixes (`ffmpeg_jni.c`, `AudioConvertActivity.kt`, `AudioToolsActivity.kt`):**
  - Flush `dec_ctx` (`avcodec_send_packet(dec_ctx, NULL)`), `SwrContext` (`swr_convert(..., NULL, 0)`), `abuffer` (`av_buffersrc_add_frame_flags(src_ctx, NULL, 0)`), and remaining `< frame_size` samples in `AVAudioFifo` at EOF across ALL 5 native audio functions (`nativeConvertAudio`, `nativeTrimMedia`, `nativeJoinAudio`, `nativeFilterAudio`, `nativeDenoiseAudio`).
  - Track `written_packets > 0` / `written_samples > 0` in every native audio function and return `JNI_FALSE` on 0-frame output.
  - Guard `dec_ctx->sample_rate <= 0` before `swr_alloc_set_opts2`; use `write_header_faststart()` for all `.m4a` outputs; clamp single-file `EXTRA_PRESELECTED_PATHS` in `AudioToolsActivity.kt:137-140`; transfer TV focus to `btnCancelOp` when `btnProcess` disables; fix `app/src/main/cpp/lame/config.h:26,30` `SIZEOF_LONG` for 32-bit ARM (`#ifdef __LP64__ 8 #else 4`).

1. **`aud_video_to_mp3` (`AudioConvertActivity.kt`, `ffmpeg_jni.c:1270-1406`):**
   - Call `lame_set_bWriteVbrTag(gfp, 0)` (or seek to 0 and write `lame_get_lametag_frame` after `lame_encode_flush`) so byte 0 does not contain an unpopulated all-zero placeholder VBR frame.
   - Flush `dec_ctx` & `swr` at EOF, require `written_bytes > 0`, add TV bitrate selector (`activity_audio_convert_tv.xml`), pass explicit `EXTRA_LOCK_FORMAT` / `EXTRA_IS_VIDEO_TO_MP3` boolean (instead of comparing localized title string), and sync mobile chip group to `EXTRA_DEFAULT_FORMAT`.
2. **`aud_cut` (`AudioToolsActivity.kt:275-281`, `ffmpeg_jni.c:1566-1686`):**
   - Skip `AV_DISPOSITION_ATTACHED_PIC` / non-audio streams when trimming audio files (fixes crash/corruption on MP3/M4A/FLAC/OGG/WAV with album cover art!).
   - Remove the `start_sec - 0.5` video hack for audio-only trimming (or decode+re-encode for sample-exact audio cuts & clean FLAC STREAMINFO metadata).
   - Probe & display audio duration, validate `start >= 0`, `end > start`, `start < duration`, handle `AV_NOPTS_VALUE` by accumulating sample duration, and require `packets_written > 0`.
3. **`aud_convert` (`AudioConvertActivity.kt`, `ffmpeg_jni.c:1270-1538`):**
   - Fix LAME VBR tag, add full decoder/Swr/FIFO EOF flush (fixes FLAC dropping up to 105 ms & WAV/M4A tail truncation), clamp/resample AAC output sample rate to nearest MPEG-4 AAC supported rate (e.g., 44100/48000 Hz), fix OPUS `enc_fmt = AV_SAMPLE_FMT_FLTP` (if exposed, or align formats cleanly), disable bitrate controls for lossless WAV/FLAC, add TV bitrate controls, and fix wrong failure toast (`AudioConvertActivity.kt:241-243`: never say `"This video has no audio track"` when converting an audio file!).
4. **`aud_join` (`AudioToolsActivity.kt`, `ffmpeg_jni.c:2174-2291`):**
   - Fail clearly (return `JNI_FALSE`) if any input track fails to open/decode/stage instead of silently skipping broken tracks and returning `JNI_TRUE`.
   - Flush `dec_ctx` and `swr` at the end of each track + drain final `< 1024` samples from `AVAudioFifo`; add NULL checks on `fifo`/`out_pkt`/`out_f`/`jpath`/`in_path`; check `staged.size >= 2` before JNI; add UI to reorder/remove/clear tracks.
5. **`aud_remove_silence` (`AudioToolsActivity.kt:287-292`, `ffmpeg_jni.c:2294-2474`):**
   - Flush `dec_ctx`, send `av_buffersrc_add_frame_flags(src_ctx, NULL, 0)` to drain `silenceremove`'s internal 0.5 s buffer, flush `swr`, and drain remaining `AVAudioFifo` samples (fixes losing ≥0.5 s of real speech at the end of EVERY file!).
   - Include leading silence trimming (`start_periods=1:start_duration=0.1:start_threshold=${db}dB:stop_periods=-1:stop_duration=${dur}:stop_threshold=${db}dB`) and wire min-silence-duration (`media_silence_dur_label`).
   - Return specific "all silence / 0 frames output" signal so UFM informs the user instead of showing "Done!" on an empty `.m4a`; fix progress calculation when `in_ctx->duration <= 0`; add TV `SeekBar` focus styling.
6. **`aud_speed_pitch` (`AudioToolsActivity.kt:179-187, 293-307`, `ffmpeg_jni.c:2294-2474`):**
   - **Root cause fix #1 (sample rate):** Prepend `aresample=44100` BEFORE `asetrate=%d` (i.e. `aresample=44100,asetrate=%d,aresample=44100,...`) — OR compute `targetRate = dec_ctx->sample_rate * pitchFactor` in native C — so 48 kHz Android recordings, 16 kHz memos, 22.05 kHz, and 96 kHz files maintain exact requested pitch and speed!
   - **Root cause fix #2 (tempo compensation range):** Chain two `atempo` filters whenever `speed / pitchFactor` is outside `[0.5, 2.0]` (e.g., `4.0 -> atempo=2.0,atempo=2.0`; `0.25 -> atempo=0.5,atempo=0.5`) instead of clamping `tempoComp.coerceIn(0.5, 2.0)`!
   - Flush `abuffer`/decoder/Swr/FIFO at EOF; set `seekParam1.keyProgressIncrement = 5` (divides `50` cleanly so TV D-pad lands squarely on `1.00×`!) and add TV SeekBar focus styling.
7. **`aud_voice_cleaner` (`AudioToolsActivity.kt:308-313`, `ffmpeg_jni.c:2477-2644`):**
   - **Root cause fix (10 ms comb-filtering/echo):** Maintain a 480-sample (`rnn_n`) delay ring buffer on `rnn_in` (pre-filled with zeros for frame 0) so `dry` is aligned 1-to-1 with `rnnoise_process_frame`'s 480-sample overlap-add latency (`denoise.c:296-301, 405-412`) before computing `blended[k] = clamp((rnn_out[k] * wet + delayed_in[k] * dry) / 32768.0f, -1.0f, 1.0f)`!
   - Flush `dec_ctx`, `swr`, pad & run remaining `< 480` samples in `in_fifo` + 1 zero-padded synthesis tail frame through RNNoise, and drain remaining `< 1024` samples in `out_fifo`; support stereo via dual `DenoiseState` instances (or notify user on video-to-audio extraction); require `written_samples > 0`.

---

### 7. Existing UFM Utilities Exact Fixes (All 4 Tools)
1. **`util_scanner` (`DocumentScannerActivity.kt:131-136, 159, 433-441, 507-526, 568-606`, `ToolsHubActivity.kt:389`):**
   - Hide `util_scanner` on TV in `ToolsHubActivity` (or display a proper `"Document Scanner requires a camera and is only available on mobile"` toast instead of `R.string.scanner_no_pages` = `"No pages scanned yet"`).
   - Sanitize `nameInput` for path separators (`/`, `\`, `..`); route header `btnBack` through unsaved-pages check; wrap `FileInputStream` and `PDDocument`/`PDPageContentStream` in `.use {}`; add `RCloneShareClient.prepareForBrowse` and Paired TV resolution in `uploadToNetwork`.
2. **`util_gif_creator` (`GifCreatorActivity.kt:68-118, 152-190, 320, 361-364, 428-477, 544-551`):**
   - Change `networkShareId` from `Long` to `String?` (matching UUID `NetworkShare.id`) and replace the empty `uploadGifFile()` stub with `ToolFileStagingHelper.publishOutputFiles(...)` (cleaning up temp files in `finally`).
   - Add an `"Add Images"` button to `activity_gif_creator.xml` / `_tv.xml` (fixing the 1-image dead end); prevent attaching duplicate `ItemTouchHelper` instances in `addGifImagesLauncher`; use unified image decoder (for JXL/AVIF/HEIC); wrap `FileOutputStream` in `.use {}` and delete `tempOutputFile` on error.
3. **`util_analyzer` (`ToolCatalog.kt:489`, `StorageAnalyzerActivity.kt`):**
   - Change catalog icon from `R.drawable.ic_tools_hub` to `R.drawable.ic_analyzer`; verify Mobile & TV launch/return navigation.
4. **`util_vault` (`VaultActivity.kt:76, 133, 198-206`, `AndroidManifest.xml:725-727`):**
   - Add `android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden"` (or preserve session across config changes safely without clearing key cache / cancelling active jobs on rotation) and move `EncryptedSharedPreferences` initialization off the main thread.
