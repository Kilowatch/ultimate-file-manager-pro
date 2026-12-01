# Specification: Full Adobe DNG & Camera RAW Image Parity

## Overview
Bring Adobe Digital Negative (`.dng`) — including standard DNG 1.0–1.5, DNG 1.6/1.7, lossy/JPEG-XL DNG, Apple ProRAW, Samsung Expert RAW, and 16-bit linear DNG — to full feature parity with standard image formats (JPEG, PNG, WebP, HEIC, AVIF, JXL) across Ultimate File Manager Pro. In addition, extend viewing, thumbnails, metadata inspection, conversion, safe editing, and image classification parity to as many common camera RAW formats as possible (such as Canon CR2/CR3, Nikon NEF/NRW, Sony ARW, Fujifilm RAF, Olympus ORF, Panasonic RW2, Pentax PEF, Samsung SRW, Hasselblad 3FR, and Leica RWL) so photographers and power users can browse, preview, inspect, organize, and convert RAW photos seamlessly across local, external, network, and cloud storage.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon Appstore, FOSS / F-Droid)
- **Browser Modes (if applicable):** Standalone, Tabbed, and Twin Window (for both Local/SAF and Network/Cloud browsers), plus standalone viewers, media tools, Storage Analyzer, Recent Files, Flat View, Bookmarks, DLNA Server, and System Picker

## User Stories
- As a photographer on Mobile or Android TV, I want to open and view `.dng` (including ProRAW, Expert RAW, DNG 1.6/1.7, and linear DNG) and other camera RAW photos in full quality with zoom, pan, rotate, and slideshow support so that I do not need a separate app to review my shoots.
- As a user browsing folders on internal storage, SD cards, USB-OTG drives, or network/cloud shares, I want fast, accurate thumbnails for `.dng` and camera RAW files—even when files exceed 15–60 MB—so that I can visually scan my photos without blank placeholders or crashes.
- As a user editing or cropping a `.dng` or camera RAW photo in the viewer or slideshow, I want my original RAW file to remain untouched and the edited result saved as a valid high-quality JPEG (`*_edited.jpg`) with a brief notice so that I never produce a corrupted `.dng` file or lose my original negative.
- As a user inspecting file properties or EXIF metadata on a `.dng` or camera RAW file, I want to see accurate sensor dimensions (width × height and megapixels), camera EXIF details, and use EXIF-based batch renaming, while being clearly informed that in-place EXIF stripping is not supported on RAW files.
- As a user converting or creating media, I want to batch-compress/convert `.dng` and camera RAW files to JPEG, PNG, or WebP, include them in PDF exports and GIF creations, and pick them as custom icons or music cover art just like standard images.
- As a user searching, analyzing storage, or browsing Recents, Flat View, Duplicates, Bookmarks, Torrents, or DLNA, I want `.dng` and supported camera RAW files to be classified and presented as Images everywhere in the app.

## Functional Requirements

### Viewing, Slideshow & External Intents
- **FR-01 (Full-Resolution Viewing):** Users must be able to open and view `.dng` files (standard DNG 1.0–1.5, DNG 1.6/1.7, lossy/JPEG-XL DNG, Apple ProRAW, Samsung Expert RAW, 16-bit linear DNG) and supported camera RAW formats in the image viewer from local storage, SAF/USB-OTG volumes, network/cloud locations, and external content URIs, with correct EXIF orientation applied.
- **FR-02 (Viewer Info Display):** When viewing a `.dng` or camera RAW image, the viewer info bar must display accurate sensor dimensions (width × height), file size, and the format indicator (e.g., `DNG` or the RAW format extension).
- **FR-03 (Slideshow Support):** Slideshow playback on both Mobile and Android TV must render `.dng` and supported camera RAW files identically to standard images.
- **FR-04 (Safe Draw / Crop & Save):** Drawing on or cropping a `.dng` or camera RAW photo in the image viewer or slideshow must never overwrite or write non-RAW bytes into a `.dng`/RAW extension. The original file must remain untouched, the edited image must be saved as a valid high-quality JPEG (`*_edited.jpg`), and a brief non-blocking notice must inform the user that the edited copy was saved as JPEG.
- **FR-05 (External "Open With"):** Opening a `.dng` or supported camera RAW file from another app must launch the image viewer even when the incoming intent supplies a generic MIME type (such as `application/octet-stream` or `*/*`) as long as the URI or display name has a `.dng` or supported RAW extension.

### Thumbnails (Local, External, Network, Cloud & System Picker)
- **FR-06 (Local & SAF/USB-OTG Thumbnails):** File browsers (Standalone, Tabbed, Twin Window), Recent Files, Flat View, and Bookmarks must generate and cache thumbnails for `.dng` and supported camera RAW files on local storage and SAF/USB-OTG drives without copying full files to cache when direct file-descriptor access is available.
- **FR-07 (Network & Cloud Thumbnails — Overcoming the 5 MB Limit):** Network and cloud thumbnail generation must support `.dng` and camera RAW files larger than 5 MB without truncating them:
  - On random-access network shares (e.g., SMB, SFTP, NFS), thumbnail extraction must read only the file headers and embedded preview data without downloading the full multi-megabyte RAW file whenever an embedded preview is present.
  - On stream-only network or cloud shares (e.g., FTP, WebDAV, Google Drive, OneDrive, Dropbox, S3, DLNA) or when no embedded preview is available via partial read, thumbnail generation may stream to temporary storage up to a cap of **40 MB on Mobile** and **20 MB on Android TV** (cleaning up temporary files immediately after). Files exceeding the cap or failing download must gracefully fall back to a generic DNG/RAW image icon.
- **FR-08 (System Picker / Documents Provider Thumbnails):** The app's system file picker / documents provider must return proper thumbnails for `.dng` and supported camera RAW files.

### File Properties, EXIF & Tagging
- **FR-09 (File Properties):** File Properties for `.dng` and supported camera RAW files must display the Dimensions row with accurate sensor width × height and megapixels, along with a clear format description (e.g., `"Adobe DNG image (.dng)"` or corresponding RAW image label).
- **FR-10 (EXIF Inspection & Batch Rename):** EXIF inspection and EXIF-based batch renaming must work on `.dng` and supported camera RAW files.
- **FR-11 (EXIF Strip / GPS Removal Guard):** EXIF metadata on `.dng` and camera RAW files is read-only:
  - Triggering single-file "Strip EXIF" or "Remove GPS" on a `.dng` or camera RAW file must not modify or corrupt the file and must show a clear message explaining that EXIF metadata can be viewed for RAW files, while in-place stripping is only supported for JPEG, PNG, and WebP.
  - Running batch EXIF stripping across a mixed selection must skip `.dng` and camera RAW files gracefully without failing the batch and report the skipped count clearly.
- **FR-12 (File Tags):** File tag reading must extract EXIF keywords from `.dng` (and supported RAW files where readable), while tag edits/writes must remain strictly in the app's local tag database without attempting to write metadata back into the RAW file.

### Media Conversion, Creation & Pickers
- **FR-13 (Image Compress / Convert):** Users must be able to select `.dng` and supported camera RAW files in Image Compress / Convert and batch-convert them to JPEG, PNG, or WebP. When "Original format" is selected for a `.dng` or RAW input, the output must cleanly default to `.jpg`.
- **FR-14 (Convert to PDF):** Users must be able to convert `.dng` and supported camera RAW files into PDF pages with proper EXIF orientation applied.
- **FR-15 (GIF Creator):** Users must be able to include `.dng` and supported camera RAW files as source frames when creating animated GIFs.
- **FR-16 (Custom Icons & Music Cover Art):** Users must be able to pick `.dng` and supported camera RAW files when setting custom folder/app icons or selecting album cover art in the Music Tagger (converting the selected image cleanly for embedding as JPEG cover art).

### App-Wide Image Classification & Services
- **FR-17 (Consistent Image Classification):** `.dng` and supported camera RAW extensions must be classified as **Images** (and excluded from "Other") consistently across:
  - Indexed Search and Storage Analyzer category breakdowns
  - Recent Files image filtering
  - Flat View image filtering and thumbnails
  - Duplicate Analyzer photo/image classification
  - Bookmarks image detection and thumbnail generation
  - Torrent file list image classification
- **FR-18 (DLNA Media Server):** The built-in DLNA media server must advertise `.dng` with the MIME type `image/x-adobe-dng` (and appropriate image MIME types for other supported RAW formats where applicable).

## Non-Functional Requirements
- **NFR-01 (Thumbnail Speed):** Local thumbnails for `.dng` and RAW files containing embedded previews should render nearly instantaneously without full RAW sensor demosaicing.
- **NFR-02 (Memory & Android TV Safety):** Decoding and viewing large 15–60 MB `.dng`/RAW files must never load the entire raw file needlessly into application heap memory and must cap decoded display resolution (e.g., 2048 px maximum dimension) so low-RAM Android TV devices and older Mobile devices do not suffer out-of-memory crashes.
- **NFR-03 (No Unnecessary Full-File Copies):** Opening or thumbnailing `.dng`/RAW files over SAF/USB-OTG or random-access network shares (SMB/SFTP/NFS) must avoid copying entire multi-megabyte files to local cache whenever direct descriptor or range-read access is possible.
- **NFR-04 (Plain TIFF Isolation):** Standard `.tif`/`.tiff` files must not be misidentified or broken by DNG-specific detection; DNG identification must distinguish DNG files from standard TIFF images.
- **NFR-05 (Platform, Store & License Compliance):** All flavors (Google Play, Amazon, and FOSS / F-Droid) must build cleanly with FOSS-compatible open-source licensing, 16 KB memory page-size compatibility on Android, and release build optimization/obfuscation/shrinking scores maintained above 80%.
- **NFR-06 (Localization & User-Facing Strings):** Any new user-facing notices (such as the JPEG save notice and RAW EXIF read-only notice) must be properly defined as string resources, and any modified existing English strings must follow the project's translation cleanup policy.

## Edge Cases & Error States
- **Corrupt, truncated, or unsupported RAW/DNG file:** Must fail gracefully without crashing the viewer, slideshow, thumbnail loader, or batch tool, falling back to a clear error state in the viewer or a generic image icon in lists.
- **DNG/RAW without an embedded JPEG preview:** Must still produce a valid full-resolution image and thumbnail via full RAW decoding rather than showing a blank tile or failing.
- **Modern/complex DNG variants (DNG 1.6/1.7, JPEG-XL DNG, Apple ProRAW, Samsung Expert RAW, 16-bit linear DNG):** Must decode reliably even on Android versions whose built-in system decoder does not support these profiles.
- **Plain `.tif`/`.tiff` files:** Must continue to be handled normally and not misclassified as `.dng`.
- **Oversized stream-only network/cloud RAW files (> 40 MB Mobile / > 20 MB TV):** Must abort download safely without exhausting storage or memory and display a generic DNG/RAW placeholder icon.
- **Temporary file cleanup:** Any temporary cache file created while streaming a network/cloud RAW thumbnail must always be deleted on both success and failure.
- **Read-only SAF / USB-OTG storage:** Viewing, thumbnailing, properties, and EXIF reading must work on read-only volumes; attempting to save an edited copy to a read-only location must fail cleanly with a user-visible error.
- **Mixed-format batch operations:** Batch EXIF strip, batch compress/convert, PDF export, and GIF creation with a mix of JPEG/PNG and `.dng`/RAW files must complete cleanly without aborting the entire batch on RAW items.
- **EXIF orientation tags:** Rotated portrait/landscape `.dng` and RAW photos must display upright across thumbnails, full viewer, slideshow, PDF export, GIF frames, and converted outputs.

## Out of Scope
- Raw photographic development and non-destructive editing controls (exposure, white balance, shadows/highlights, noise reduction, lens profiles, or custom demosaic tuning).
- Saving or re-encoding modified images back into `.dng` or proprietary camera RAW formats.
- Writing or modifying EXIF, IPTC, or XMP metadata in-place inside `.dng` or camera RAW files.
- Proprietary or encrypted camera RAW formats that have no open-source decoding support.

## Success Criteria
- [ ] Standard DNG (1.0–1.5), DNG 1.6/1.7, JPEG-XL DNG, Apple ProRAW, Samsung Expert RAW, 16-bit linear DNG, and common camera RAW formats (e.g., CR2, CR3, NEF, ARW, RAF, ORF, RW2) open cleanly in the image viewer and slideshow on both Mobile and Android TV with zero OOM crashes.
- [ ] Thumbnails generate rapidly and reliably for `.dng` and supported camera RAW files across local storage, SAF/USB-OTG, System Picker, random-access network shares (without full-file download), and stream-only network/cloud shares (up to 40 MB mobile / 20 MB TV, with graceful icon fallback beyond the cap).
- [ ] Cropping or drawing on a `.dng` or RAW photo in the viewer or slideshow leaves the original file intact and saves a valid `*_edited.jpg` with a non-blocking user notice.
- [ ] File Properties displays accurate sensor dimensions (W × H and MP) and format description for `.dng` and supported RAW files.
- [ ] EXIF viewing and EXIF-based batch renaming succeed on `.dng`/RAW files; single-file EXIF strip / GPS removal shows a clear unsupported notice without modifying the file; batch EXIF strip skips RAW files cleanly and reports the skipped count.
- [ ] Image Compress/Convert (including "Original" → `.jpg`), Convert to PDF, GIF Creator, Custom Icons, and Music Tagger cover picker all accept and accurately decode `.dng` and supported RAW files.
- [ ] `.dng` and supported RAW files are consistently classified as Images in Indexed Search, Storage Analyzer, Recent Files, Flat View, Duplicate Analyzer, Bookmarks, Torrent file lists, and advertised properly by the DLNA server.
- [ ] External "Open With" intents for `.dng`/RAW files (including generic MIME types) route cleanly to the image viewer.
- [ ] Release builds succeed across Mobile and TV for Google, Amazon, and FOSS flavors, passing license checks, 16 KB page-size alignment, and maintaining > 80% R8 optimization, obfuscation, and shrinking scores.
