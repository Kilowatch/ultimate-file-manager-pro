# Specification: First-Page Document & Openable File Thumbnails

## Overview
Extend UFM's thumbnail generation, caching, and display pipeline so that **all natively openable document and readable file formats** that currently show only generic file-type icons — **PDF, PowerPoint/Presentations, Word/RTF/Visio, Excel/Spreadsheets/CSV, EPUB e-books, and Text/Markdown/HTML/Code/Config/Subtitle files** — display a crisp **first-page or cover thumbnail preview** across both Mobile and Android TV file browsers (Local, SAF, and Network/Cloud storage). Thumbnails are generated off the main thread using UFM's existing bundled engines (zero new third-party dependencies, 100% FOSS-compatible), cached persistently in UFM's existing local and network WebP + Room thumbnail caches (with strict Vault/private-path cache isolation), and controlled by a dedicated **Document Thumbnails** toggle (ON by default) in both Local and Network Thumbnail Settings.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV (`isTv` dual layouts and TV D-pad focus compliance)
- **Store Flavours:** All flavours (Google Play, Amazon, FOSS / F-Droid — zero proprietary SDKs or new dependencies)
- **Browser Modes:** All 4 browser implementations across all 3 container modes — Standalone (`FileBrowserActivity`, `NetworkBrowserActivity`), Tabbed (`FileBrowserFragment`, `NetworkBrowserFragment`), Twin Window (`FileBrowserFragment`, `NetworkBrowserFragment`), plus Search (`SearchActivity`), Full Recents (`RecentFilesActivity`), Home Recents strip (`HomeRecentFilesListAdapter`), Recycle Bin (`RecycleBinAdapter`), SAF File Picker (`SafPickerActivity`), and `UfmDocumentsProvider`.

## User Stories
- As a UFM user browsing folders of PDFs, Word documents, Excel spreadsheets, and PowerPoint decks, I want each file's thumbnail to show its actual first page/slide/sheet instead of a generic icon so I can visually recognize the right document at a glance.
- As a UFM user browsing EPUB e-books and text/Markdown/HTML/code files, I want e-books to show their book cover and readable text/code files to show a miniature first-page preview so every readable file UFM can open has a meaningful thumbnail.
- As a UFM user browsing SMB, SFTP, FTP, WebDAV, Google Drive, OneDrive, Dropbox, S3, or RClone shares, I want document thumbnails to work on remote shares too without downloading huge files or stalling the UI.
- As a UFM user on Mobile or Android TV, I want a dedicated **Document Thumbnails** setting (enabled by default) inside both Local and Network Thumbnail Settings so I can turn document thumbnails off independently of photo/video thumbnails if desired.
- As a privacy-conscious UFM Vault user, I want decrypted files viewed inside a Vault to never leak document or media thumbnails into external/public thumbnail caches or databases.

## Functional Requirements

### 1. Supported File Categories & First-Page Rendering
- **FR-01 (Canonical Document Thumbnail Registry):** Define a single canonical extension registry (`FileViewerRouter.DOCUMENT_THUMBNAIL_EXTENSIONS` / `isDocumentThumbnailSupported(ext)` and per-category helpers) covering every natively openable document/readable format while explicitly excluding Archives (`zip`, `7z`, `rar`, `tar`, `gz`, `bz2`, `xz`, `zst`, `tgz`, `txz`, `tzst`, `tbz`, `tbz2`) and Torrents (`torrent`), which remain generic file-type icons.
- **FR-02 (PDF First-Page Thumbnails — `.pdf`):** Render page 0 of local, SAF (`content://` via `ParcelFileDescriptor`), and cached remote PDFs using Android's built-in `android.graphics.pdf.PdfRenderer` on a crisp white page background, scaled to UFM's 512px max thumbnail dimension while preserving aspect ratio. Password-protected or corrupt PDFs MUST fail gracefully back to the generic PDF icon without crashing or leaking descriptors.
- **FR-03 (Presentation / PowerPoint Slide-1 Thumbnails — `.pptx`, `.pptm`, `.ppsx`, `.potx`, `.potm`, `.ppt`, `.pps`, `.pot`, `.odp`, `.fodp`, `.otp`):**
  - **Fast Path (Embedded Thumbnail):** For OOXML (`.pptx`/`.pptm`/`.ppsx`/`.potx`/`.potm`), check `docProps/thumbnail.jpeg` and `docProps/thumbnail.png` in the ZIP first; for ODF (`.odp`/`.fodp`/`.otp`), check `Thumbnails/thumbnail.png` first.
  - **Fallback Path (Slide 1 Render):** If no embedded thumbnail exists (or decoding fails), extract Slide 1 content (OOXML `ppt/slides/slide1.xml` + first slide image in `ppt/media/*`; legacy `.ppt`/`.pps`/`.pot` via Apache POI `HSLFSlideShow`; ODF `content.xml` first `<draw:page>`) and render a clean miniature 16:9 Slide 1 card onto a `Bitmap` `Canvas` (slide background, accent header bar, slide title, bullet lines, and embedded image thumbnail if present).
- **FR-04 (Word / Office Document / RTF / Visio Page-1 Thumbnails — `.docx`, `.docm`, `.dotx`, `.dotm`, `.doc`, `.dot`, `.rtf`, `.vsdx`):**
  - **Fast Path (Embedded Thumbnail):** For OOXML/Visio ZIP packages (`.docx`, `.docm`, `.dotx`, `.dotm`, `.vsdx`), check `docProps/thumbnail.jpeg` and `docProps/thumbnail.png` first.
  - **Fallback Path (Page 1 Sheet Render):** Extract the first ~2 KB of document text (OOXML `word/document.xml` `<w:p>`/`<w:t>`; legacy `.doc`/`.dot` via Apache POI `HWPFDocument`/`WordExtractor`; `.rtf` via control-word stripping; `.vsdx` via first page XML `<vt:Text>`/`<Text>`) and render a crisp miniature white document page onto a `Bitmap` `Canvas` (page margins, subtle document-type accent bar, heading/body line typography).
- **FR-05 (Excel / Spreadsheet / CSV Sheet-1 Thumbnails — `.xlsx`, `.xlsm`, `.xltx`, `.xltm`, `.xls`, `.xlt`, `.xlsb`, `.csv`):**
  - **Fast Path (Embedded Thumbnail):** For OOXML spreadsheets (`.xlsx`, `.xlsm`, `.xltx`, `.xltm`), check `docProps/thumbnail.jpeg` and `docProps/thumbnail.png` first.
  - **Fallback Path (Sheet 1 Grid Render):** Extract the first ~14 rows × ~6 columns of Sheet 1 (OOXML streaming `xl/sharedStrings.xml` + `xl/worksheets/sheet1.xml`; legacy `.xls`/`.xlt` via Apache POI `HSSFWorkbook` + `DataFormatter`; `.csv` via bounded first-16-KB line reader supporting `,`/`;`/`\t` delimiters) and render a crisp miniature spreadsheet grid onto a `Bitmap` `Canvas` (green spreadsheet header strip, column letters `A, B, C...`, row numbers, light cell gridlines, and clipped cell values).
- **FR-06 (EPUB E-Book Cover Thumbnails — `.epub`):**
  - **Fast Path (ZIP Cover Extraction — No Full Extraction):** Read `META-INF/container.xml` -> OPF file directly from `ZipFile` / `ZipInputStream`, locate the cover image via EPUB 3 `properties="cover-image"` or EPUB 2 `<meta name="cover" content="..."/>` (falling back to any manifest image whose id/href contains `"cover"`), and decode that single image entry with bounded `inSampleSize` without extracting the rest of the book to disk.
  - **Fallback Path (Book Cover Card):** If an EPUB has no cover image, render a clean book-cover card onto a `Bitmap` `Canvas` using the `<dc:title>` and `<dc:creator>` parsed from the OPF metadata.
- **FR-07 (Text / Markdown / HTML / Code / Config / Subtitle / DAT Page-1 Thumbnails):**
  - Covers all `FileViewerRouter.TEXT_EXTENSIONS`, `SUBTITLE_EXTENSIONS`, dot-config files (`.env*`, `.gitignore`, `.htaccess`, etc.), and UTF-8 `.dat` files (binary `.dat` files fall back to the generic icon).
  - Read **only the first 8 KB** (streaming/bounded read — never load multi-megabyte log or source files into memory).
  - Render a crisp miniature Page 1 preview onto a `Bitmap` `Canvas`:
    - Plain text, Markdown (`.md`, `.markdown`, etc.), HTML (`.html`, `.htm`, `.xhtml`), and Subtitles (`.srt`, `.vtt`, etc.): clean white page with lightweight Markdown heading/list formatting or HTML body-text extraction (stripping `<style>`/`<script>`/tags).
    - Source code, JSON, XML, YAML, TOML, SQL, shell scripts, and config files: clean subtle dark/slate or light-tinted code-page sheet with monospace lines, line-number gutter, and subtle format tag so code files look distinct from prose documents.
- **FR-08 (Visual Polish & Theme Contrast):** Rendered white/light document thumbnails MUST include a subtle 1px border/frame (and optional crisp corner fold or subtle format badge such as `PDF`, `DOCX`, `XLSX`, `PPTX`, `EPUB`) so white document pages remain clearly distinguishable against Light Mode backgrounds as well as Dark Mode / TV glass surfaces.

### 2. Local, SAF, Network & Cloud Pipeline Integration
- **FR-09 (Local & SAF Persistent Disk Cache Integration):** Integrate `DocumentThumbnailRenderer` into `LocalThumbnailCacheManager` so generated document thumbnails are persisted as WebP (max 512px, quality 80) inside `local_thumbnails` and indexed in `ufm_local_thumbnails.db` with the same `lastModified` + `fileSize` invalidation and quota enforcement as media thumbnails. Support both local `File` paths and SAF `content://` URIs (using `ContentResolver.openFileDescriptor` for PDFs and `ContentResolver.openInputStream` / bounded temp staging for ZIP/POI office formats).
- **FR-10 (Network & Cloud Persistent Disk Cache Integration):** Integrate `DocumentThumbnailRenderer` into `NetworkThumbnailCacheManager` across all supported network/cloud protocols (SMB, SFTP, SCP, FTP, NFS, WebDAV, DLNA, Google Drive, OneDrive, Dropbox, AWS S3, iDrive e2, RClone):
  - **Remote Size Caps:** Enforce a **20 MB** max download cap for binary/ZIP documents (PDF, Word, Excel, PowerPoint, EPUB, RTF, Visio), and a **64 KB** head-only stream cap for plain Text/Markdown/HTML/Code/Config/Subtitle/CSV files (never download whole remote log/CSV files!).
  - Always clean up any temporary downloaded file in `finally`, respect `RETRIEVER_TIMEOUT_MS` (15s), and respect `NetworkThumbnailCacheManager`'s `Semaphore(3)` concurrency cap and quota limit.
- **FR-11 (Universal Browser & Surface Coverage):** Enable document thumbnail loading across all thumbnail-capable surfaces:
  - `FileAdapter` (List, Compact, Grid, Grid Overlay, and TV layouts — covers Standalone `FileBrowserActivity`, Tabbed & Twin Window `FileBrowserFragment`, `SearchActivity`, and `RecentFilesActivity`)
  - `NetworkFileAdapter` (List, Grid, and TV layouts — covers Standalone `NetworkBrowserActivity`, Tabbed & Twin Window `NetworkBrowserFragment`)
  - `HomeRecentThumbnailLoader` (Home screen Recents strip on Mobile & TV)
  - `RecycleBinAdapter` (Local and Network deleted documents on Mobile & TV)
  - `SafPickerActivity` (Local and Network file picker on Mobile & TV)
  - `UfmDocumentsProvider` (advertise `FLAG_SUPPORTS_THUMBNAIL` and serve cached/generated document thumbnails to external SAF clients)
  - `CustomCanvasCardBinder` (continue supporting PDF via `PdfThumbnailHelper` / unified renderer)
- **FR-12 (Vault & Private Path Privacy Guard):** Before writing any thumbnail (document OR media) to persistent external/public disk cache (`local_thumbnails`) or `ufm_local_thumbnails.db`, `LocalThumbnailCacheManager` MUST check `PlaybackResumePolicy.isPrivateOrVaultPath(path, context.filesDir.absolutePath, context.cacheDir.absolutePath)`. Paths under `vault_mirror/`, `vault/`, or internal `cacheDir` MUST NEVER be written to external/public disk cache or Room DB (render memory-only or skip persistent caching so zero decrypted Vault thumbnails persist after the Vault closes).

### 3. Settings, Persistence & Android TV UI
- **FR-13 (Dedicated "Document Thumbnails" Setting — Local & Network):**
  - Add `isDocumentThumbnailsEnabled(context)` / `setDocumentThumbnailsEnabled(context, enabled)` (default **`true`**) to BOTH `ThumbnailPreferenceManager` (`"thumbnail_prefs"`, key `"show_document_thumbnails"`) and `NetworkThumbnailPreferenceManager` (`"network_thumbnail_prefs"`, key `"network_document_thumbnails_enabled"`).
  - Document thumbnails are generated ONLY when BOTH the master thumbnail toggle (`isEnabled`) AND the corresponding `isDocumentThumbnailsEnabled` toggle are `true`.
- **FR-14 (Thumbnail Settings UI — Mobile & Android TV):**
  - Add a **Document Thumbnails** toggle row/card (title + concise subtitle listing PDF, Office, EPUB, Text/Code) to `LocalThumbnailSettingsActivity` (`activity_local_thumbnails.xml` and `activity_local_thumbnails_tv.xml`) and `NetworkThumbnailSettingsActivity` (`activity_network_thumbnails.xml` and `activity_network_thumbnails_tv.xml`).
  - When the master Local/Network Thumbnails toggle is OFF, visually dim/disable the Document Thumbnails sub-toggle so the dependency is immediately obvious.
  - **Android TV Focus & Readability Compliance:** On `activity_local_thumbnails_tv.xml` and `activity_network_thumbnails_tv.xml`, the new Document Thumbnails row MUST follow UFM's TV Focus Standard:
    - **Focused State:** Standard yellow focus highlight (respecting Colorblind Palette) with high-contrast dark text and icons via `TvFocusHelper` / `SettingsActivity` TV row focus styling.
    - **Selected / Checked State (Unfocused):** Switch/toggle state clearly visible when unfocused.
    - **Unfocused State:** Visible frosted glass surface/outline with crisp bright white primary text and readable secondary subtitle (never dark/grey unreadable text on dark glass).
- **FR-15 (Settings Backup & Restore):** Because the new keys live inside `"thumbnail_prefs"` and `"network_thumbnail_prefs"` (already registered in `SettingsBackupManager`), they MUST export and restore automatically with zero backup version bump and full backward compatibility (older backups missing the key default to `true`).

## Non-Functional Requirements
- **NFR-01 (Smooth Scrolling & Concurrency):** All document parsing and `Canvas`/`PdfRenderer` work MUST execute on `Dispatchers.IO` bounded by existing cache semaphores (`Semaphore(4)` local, `Semaphore(3)` network), with zero main-thread I/O and immediate cancellation when a `RecyclerView` ViewHolder is recycled. TV fast-scroll deferral (`loadVisibleThumbnails`) MUST continue to apply.
- **NFR-02 (Memory Safety & OOM Prevention):**
  - Every decoded embedded image (`docProps/thumbnail.*`, EPUB cover, PPT slide image) MUST use two-pass `inJustDecodeBounds` + `inSampleSize` decoding bounded to 512px max.
  - Every `PdfRenderer`, `PdfRenderer.Page`, `ParcelFileDescriptor`, `ZipFile`, `InputStream`, and POI `Workbook`/`SlideShow`/`HWPFDocument` MUST be closed in `finally` / `.use {}` blocks.
  - Reject pathological ZIP bombs / huge XML entries (cap individual XML entry read at 512 KB for `document.xml`/`sheet1.xml`/`sharedStrings.xml`/`slide1.xml`).
  - Temporary `Bitmap`s created during disk caching MUST be recycled after WebP compression (never recycle bitmaps still held in memory caches).
- **NFR-03 (Zero New Dependencies & FOSS Compliance):** Reuse Android's built-in `PdfRenderer`, `Canvas`, `ZipFile`, and already-bundled `org.apache.poi:poi:3.17` + `poi-scratchpad:3.17`. Zero new Gradle dependencies and zero new R8 blanket `-keep` rules (maintaining >80% R8 Optimization/Obfuscation/Shrinking scores).
- **NFR-04 (Localization):** Every new user-facing string (Document Thumbnails setting title/subtitle) MUST be added to `app/src/main/res/values/strings.xml` and synced across all locales via `python -u translate_strings.py verify`. No hardcoded English strings in Kotlin/XML.
- **NFR-05 (Graceful Failure & Negative Caching):** Corrupt, empty, encrypted, or unreadable documents MUST fall back silently to their standard `FileTypeIconProvider` / `IconCustomizationManager` icon and record a short-lived in-memory negative cache entry (`path + lastModified`) so scrolling back and forth does not repeatedly re-parse broken files.

## Edge Cases & Error States
- **Password-protected PDF / encrypted Office ZIP / DRM EPUB:** Renderer catches `SecurityException` / `IOException` / `ZipException` / `EncryptedDocumentException`, records negative cache, and displays the normal file-type icon with zero crash or error toast.
- **Zero-byte or truncated document files:** Immediately skipped (`file.length() <= 0L`) and shown with generic icon.
- **Huge text / log / CSV files (e.g., 500 MB `.log` or `.csv`):** Bounded stream reads ONLY the first 8–16 KB (local) or 64 KB (network) — renders in <15ms with <100 KB RAM.
- **Large OOXML spreadsheets with huge `sharedStrings.xml` (e.g., 50 MB XML):** Stream-parse only the first ~500 shared strings or cap XML read at 512 KB, then stop reading cleanly so thumbnails never OOM.
- **Remote document > 20 MB on SMB/Drive/RClone:** Skipped cleanly without downloading; generic icon shown.
- **Binary `.dat` files:** First 4 KB checked for non-text control bytes; if binary, returns `null` (generic icon) instead of rendering garbled symbols.
- **SAF `content://` PDFs & Office files:** `PdfRenderer` uses `contentResolver.openFileDescriptor(uri, "r")`; ZIP/POI Office formats read via `contentResolver.openInputStream(uri)` (or bounded temp file in `cacheDir` deleted in `finally`).
- **Vault (`vault_mirror/`) files:** Never persisted to `local_thumbnails` disk cache or `ufm_local_thumbnails.db`.
- **Master thumbnail toggle OFF while Document Thumbnails is ON:** No document thumbnails are generated or shown; UI reflects disabled state clearly.
- **File modified on disk (same path, new content/timestamp):** Existing `lastModified` (>2s drift) and `fileSize` checks in `LocalThumbnailCacheManager` / `NetworkThumbnailCacheManager` invalidate and regenerate the thumbnail automatically.

## Out of Scope
- Archive content thumbnails (`zip`, `7z`, `rar`, `tar`, `gz`, `bz2`, `xz`, `zst`, etc.) — remain generic archive icons.
- `.torrent` file thumbnails — remain generic torrent icons.
- Multi-page thumbnail scrubbing or animated thumbnail cycling in the file browser.
- Adding heavy native rendering libraries (e.g., LibreOffice/MuPDF/Chromium) or headless `WebView` rendering inside `RecyclerView` adapters (which requires main-thread WebView inflation and degrades scroll performance).
- Fixing unrelated pre-existing adapter gaps (such as `SwipeCleanerReviewAdapter` video frames or `SettingsTransferManager` legacy key) unless directly touched.

## Success Criteria
- [ ] Local and SAF folders containing `.pdf`, `.docx`, `.doc`, `.rtf`, `.vsdx`, `.xlsx`, `.xls`, `.csv`, `.pptx`, `.ppt`, `.odp`, `.epub`, `.txt`, `.md`, `.html`, `.json`, `.kt`, `.srt` display crisp first-page / cover thumbnails in List, Grid, Compact, and TV views across Standalone, Tabbed, Twin Window, Search, Full Recents, Home Recents, Recycle Bin, and SAF Picker.
- [ ] Network & Cloud folders (SMB, SFTP, FTP, WebDAV, Drive, OneDrive, Dropbox, S3, RClone) display document thumbnails for files within the 20 MB cap (and 64 KB head-stream for text/code/CSV) without stalling scrolling or leaking temp files.
- [ ] Archives (`.zip`, `.7z`, `.rar`, etc.) and `.torrent` files continue displaying their standard file-type icons.
- [ ] Corrupt, password-protected, zero-byte, and >20 MB remote documents fall back cleanly to generic icons with zero crashes and no repeated re-parsing on scroll.
- [ ] Toggling **Document Thumbnails** OFF in Local or Network Thumbnail Settings immediately stops generating/showing document thumbnails while keeping image/video/APK/audio thumbnails active.
- [ ] Android TV Local & Network Thumbnail Settings rows display yellow focus highlight + dark text when focused, clear checked state when unfocused, and crisp white text on frosted glass when unfocused (respecting Colorblind Palette).
- [ ] Opening a Vault in `FileBrowserActivity` writes zero `.webp` files or DB rows for `vault_mirror/` paths into `local_thumbnails` or `ufm_local_thumbnails.db`.
- [ ] All new strings pass `python -u translate_strings.py verify`, and Gradle debug/release builds succeed cleanly across Mobile & TV flavours with zero new dependencies and no R8 regressions.

---

## Technical Audit Findings & Exact Fix Blueprint (Per Track)
> Grouped into non-overlapping file-ownership tracks so `/plan`, `/tasks`, and `/implement` can execute tracks concurrently via parallel subagents without re-auditing.

### Setup & Foundation (Shared Registry, Preferences, Strings, Backup)
- **Owned files:** `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/FileViewerRouter.kt`, `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThumbnailPreferenceManager.kt`, `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailPreferenceManager.kt`, `app/src/main/res/values/strings.xml`
- `FileViewerRouter.kt:41-177` — `PDF_EXTENSIONS`, `EPUB_EXTENSIONS`, `PRESENTATION_EXTENSIONS`, `SPREADSHEET_EXTENSIONS`, `OFFICE_OOXML_EXTENSIONS`, `TEXT_EXTENSIONS`, `SUBTITLE_EXTENSIONS`, `DAT_EXTENSIONS` are currently separate/private and unused by thumbnail pipelines -> Expose `DOCUMENT_THUMBNAIL_EXTENSIONS` and helper functions `isDocumentThumbnailSupported(ext: String, fileName: String = "")` and `getDocumentThumbnailCategory(ext: String, fileName: String = "")` (covering PDF, Presentation, Word/RTF/Visio, Spreadsheet/CSV, EPUB, Text/Markdown/HTML/Code/Config/Subtitles/DAT; excluding Archives & Torrents).
- `ThumbnailPreferenceManager.kt:19-34` — Only has `KEY_SHOW_MEDIA_THUMBNAILS` -> Add `KEY_SHOW_DOCUMENT_THUMBNAILS = "show_document_thumbnails"`, `isDocumentThumbnailsEnabled(context): Boolean` (default `true`), `setDocumentThumbnailsEnabled(context, enabled: Boolean)`, and convenience `isDocumentThumbnailsActive(context): Boolean = isEnabled(context) && isDocumentThumbnailsEnabled(context)`.
- `NetworkThumbnailPreferenceManager.kt:11-26` — Only has `KEY_ENABLED` -> Add `KEY_DOCUMENT_THUMBNAILS_ENABLED = "network_document_thumbnails_enabled"`, `isDocumentThumbnailsEnabled(context): Boolean` (default `true`), `setDocumentThumbnailsEnabled(context, enabled: Boolean)`, and `isDocumentThumbnailsActive(context): Boolean = isEnabled(context) && isDocumentThumbnailsEnabled(context)`.
- `SettingsBackupManager.kt:317-318, 762-765` — Already backs up and restores `"thumbnail_prefs"` and `"network_thumbnail_prefs"` generically -> Verified no structural change needed (no backup version bump).
- `app/src/main/res/values/strings.xml` — Add translatable strings for Document Thumbnails setting title & subtitle (local & network), and run `python -u translate_strings.py verify` at the end of implementation.

### Track A — Document & Readable File First-Page Renderer Engine
- **Owned files:** `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DocumentThumbnailRenderer.kt` (new), `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/PdfThumbnailHelper.kt`
- `PdfThumbnailHelper.kt:17-78` — Currently only supports local `File` path + 8 MB in-memory `LruCache` -> Add `renderFirstPageBitmap(file: File, maxSizePx: Int = 512): Bitmap?` and `renderFirstPageBitmap(context: Context, uri: Uri, maxSizePx: Int = 512): Bitmap?` (using `contentResolver.openFileDescriptor(uri, "r")`) that return an uncached `Bitmap` for disk cache managers (while keeping existing `loadFirstPageThumbnail` API intact for `CustomCanvasCardBinder`).
- `DocumentThumbnailRenderer.kt` (new object/class) — Central stateless `Dispatchers.IO` renderer with in-memory negative failure cache (`ConcurrentHashMap<String, Long>`, bounded to 512 entries) and two entrypoints:
  - `renderFromFile(file: File, extension: String, maxSizePx: Int = 512): Bitmap?`
  - `renderFromSafUri(context: Context, uri: Uri, fileName: String, extension: String, maxSizePx: Int = 512): Bitmap?`
  - `renderFromTextBytes(bytes: ByteArray, fileName: String, extension: String, maxSizePx: Int = 512): Bitmap?` (fast head-only path for remote text/code/CSV streams!)
  - Category implementations:
    1. **PDF:** Delegates to `PdfThumbnailHelper.renderFirstPageBitmap(...)`, adds subtle 1px border frame.
    2. **Presentation (`.pptx`/`.pptm`/`.ppsx`/`.potx`/`.potm`/`.ppt`/`.pps`/`.pot`/`.odp`/`.fodp`/`.otp`):** Checks `docProps/thumbnail.jpeg|png` (OOXML) or `Thumbnails/thumbnail.png` (ODF) via `ZipFile` with bounded `inSampleSize`; fallback parses Slide 1 text + optional first image (OOXML `ppt/slides/slide1.xml` + `ppt/media/*`, POI `HSLFSlideShow` for legacy `.ppt`/`.pps`/`.pot`, ODF `content.xml`) and draws a clean 16:9 Slide 1 card on `Canvas`.
    3. **Word/RTF/Visio (`.docx`/`.docm`/`.dotx`/`.dotm`/`.doc`/`.dot`/`.rtf`/`.vsdx`):** Checks `docProps/thumbnail.jpeg|png` (OOXML/VSDX); fallback extracts first ~2 KB text (`word/document.xml`, POI `HWPFDocument`/`WordExtractor`, RTF stripper, Visio `*page*.xml`) and draws a crisp miniature white document page on `Canvas` with top accent bar & subtle `DOCX`/`DOC`/`RTF`/`VSDX` tag.
    4. **Spreadsheet/CSV (`.xlsx`/`.xlsm`/`.xltx`/`.xltm`/`.xls`/`.xlt`/`.xlsb`/`.csv`):** Checks `docProps/thumbnail.jpeg|png` (OOXML); fallback extracts first ~14 rows × ~6 cols (streaming `xl/sharedStrings.xml` capped at 512 KB + `xl/worksheets/sheet1.xml`, POI `HSSFWorkbook` + `DataFormatter`, bounded 16 KB CSV parser) and draws a crisp miniature spreadsheet grid on `Canvas` with green header bar, `A..F` column headers, row numbers, gridlines, and cell text.
    5. **EPUB (`.epub`):** Reads `META-INF/container.xml` -> `.opf` directly from `ZipFile` (no disk extraction), resolves cover image (`properties="cover-image"` or `<meta name="cover">` or cover href heuristic), decodes single image with `inSampleSize`; fallback draws a clean book-cover card with `<dc:title>` and `<dc:creator>`.
    6. **Text/Markdown/HTML/Code/Config/Subtitles/DAT:** Reads first 8 KB only; rejects binary `.dat` files; strips HTML tags / simplifies Markdown syntax for prose pages or renders monospace code sheet with line-number gutter & extension tag for code/config files.

### Track B — Local, SAF, Vault Guard & Browser Adapter Integration
- **Owned files:** `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocalThumbnailCacheManager.kt`, `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt`, `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/HomeRecentThumbnailLoader.kt`, `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinAdapter.kt`, `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/SafPickerActivity.kt`, `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/UfmDocumentsProvider.kt`
- `LocalThumbnailCacheManager.kt:245-425` —
  1. **Vault Privacy Guard:** At entry of `getThumbnail()` / `generateAndCache()`, check `PlaybackResumePolicy.isPrivateOrVaultPath(filePath, context.filesDir.absolutePath, context.cacheDir.absolutePath)`. If `true`, return `null` (do NOT read/write `local_thumbnails` disk cache or `ufm_local_thumbnails.db`).
  2. **Document Gating & Generation:** Add `isDoc = FileViewerRouter.isDocumentThumbnailSupported(ext, file.name) && ThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context)` alongside `isImage || isVideo || isApk || isAudio` at lines `258-264`. Dispatch `isDoc` to `DocumentThumbnailRenderer.renderFromSafUri(...)` (when `safDocUri != null`) or `DocumentThumbnailRenderer.renderFromFile(...)`, then compress to 512px WebP and insert into Room DB identically to existing media thumbnails.
- `FileAdapter.kt:1308-1313, 1346-1351, 1611-1617, 2053-2735` — Include `isDoc` (`FileViewerRouter.isDocumentThumbnailSupported(ext, item.name) && ThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context)`) in thumbnail-eligibility checks in both `loadListThumbnail()` and `loadThumbnail()` (grid/TV), loading from `thumbnailPathCache` / `LocalThumbnailCacheManager` via Coil, with clean fallback to standard icon when `null`.
- `HomeRecentThumbnailLoader.kt:89-125` — Include `isDoc` alongside `isImage || isVideo || isAudio || isApk` so Home Recents strip shows cached/generated document thumbnails.
- `RecycleBinAdapter.kt:323-425` — Include `isDoc` for both local (`LocalThumbnailCacheManager`) and network (`NetworkThumbnailCacheManager`) deleted documents.
- `SafPickerActivity.kt:820-910` — Include `isDoc` in `canShowThumb` and `loadThumbnail()` for both local and network files.
- `UfmDocumentsProvider.kt:219-223, 741-842, 1178-1295, 1367-1371` — Include `isDocumentThumbnailSupported(ext)` in `FLAG_SUPPORTS_THUMBNAIL` check and serve cached/generated document thumbnails in `openLocalDocumentThumbnail` / `openNetworkDocumentThumbnail`.

### Track C — Network & Cloud Storage Integration
- **Owned files:** `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailCacheManager.kt`, `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkFileAdapter.kt`
- `NetworkThumbnailCacheManager.kt:248-660` —
  1. Add `isDoc = FileViewerRouter.isDocumentThumbnailSupported(ext, file.name) && NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context)` to eligibility check at lines `248-254`.
  2. **Head-only stream fast path (Text/Markdown/HTML/Code/Config/Subtitles/CSV):** Open stream via `client.openInputStream(file.path)` (with 15s timeout), read at most **64 KB** into a `ByteArray`, close stream immediately, and pass to `DocumentThumbnailRenderer.renderFromTextBytes(...)`.
  3. **Bounded temp-file path (PDF/Word/Excel/PowerPoint/EPUB/RTF/Visio):** Skip if `file.size > 20L * 1024 * 1024` (20 MB cap); otherwise download to `context.cacheDir/temp_doc_thumb_*.ext` (aborting if bytes exceed 20 MB), call `DocumentThumbnailRenderer.renderFromFile(tempFile, ext, 512)`, delete `tempFile` in `finally`, compress result to WebP in `network_thumbnails`, and index in `ufm_network_thumbnails.db`.
- `NetworkFileAdapter.kt:953-957, 1233-1237, 1518-1522` — Include `isDoc` (`FileViewerRouter.isDocumentThumbnailSupported(ext, file.name) && NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context)`) in thumbnail-eligibility checks so `NetworkFileAdapter` requests and displays cached/generated document thumbnails across Standalone, Tabbed, and Twin Window on both Mobile and TV.

### Track D — Thumbnail Settings UI (Mobile & Android TV)
- **Owned files:** `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocalThumbnailSettingsActivity.kt`, `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailSettingsActivity.kt`, `app/src/main/res/layout/activity_local_thumbnails.xml`, `app/src/main/res/layout/activity_local_thumbnails_tv.xml`, `app/src/main/res/layout/activity_network_thumbnails.xml`, `app/src/main/res/layout/activity_network_thumbnails_tv.xml`
- `LocalThumbnailSettingsActivity.kt` + `activity_local_thumbnails.xml` + `activity_local_thumbnails_tv.xml` — Add a **Document Thumbnails** toggle card/row (`switchDocumentThumbnails`) wired to `ThumbnailPreferenceManager.isDocumentThumbnailsEnabled` / `setDocumentThumbnailsEnabled`. Dim/disable row when `switchEnable` is OFF; apply TV yellow focus highlight + dark text when focused and crisp white text on frosted glass when unfocused (`TvFocusHelper` + Colorblind Palette).
- `NetworkThumbnailSettingsActivity.kt` + `activity_network_thumbnails.xml` + `activity_network_thumbnails_tv.xml` — Add a matching **Document Thumbnails** toggle card/row (`switchDocumentThumbnails`) wired to `NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled` / `setDocumentThumbnailsEnabled` with identical Mobile glass card and Android TV D-pad focus/readability compliance.
