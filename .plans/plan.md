# Implementation Plan: First-Page Document & Openable File Thumbnails

## Goals
Deliver crisp first-page and cover thumbnails for all natively openable document and readable file formats that currently fall back to generic icons (**PDF, PowerPoint/ODP, Word/RTF/Visio, Excel/CSV, EPUB, and Text/Markdown/HTML/Code/Config/Subtitles/UTF-8 DAT**), across both **Mobile** and **Android TV** (all store flavours: Google, Amazon, FOSS) and across **Local, SAF, and Network/Cloud** storage, while:
- Reusing UFM's existing WebP + Room persistent thumbnail caches (`LocalThumbnailCacheManager`, `NetworkThumbnailCacheManager`) and bundled rendering engines with **zero new third-party dependencies** and **zero new R8 blanket keep rules**.
- Protecting Vault privacy by blocking `vault_mirror/` / `vault/` / `cacheDir` paths from writing into external/public disk caches or Room databases.
- Exposing a dedicated **Document Thumbnails** toggle (ON by default) in both Local and Network Thumbnail Settings (Mobile & TV, conforming to `UFMStandard` and TV D-pad focus/readability rules) with automatic `SettingsBackupManager` support.
- Keeping Archives (`.zip`, `.7z`, `.rar`, `.tar`, etc.) and `.torrent` files as generic file-type icons.

---

## Architecture Overview

```mermaid
flowchart TD
    UI["FileAdapter / NetworkFileAdapter / HomeRecentThumbnailLoader\nRecycleBinAdapter / SafPickerActivity / UfmDocumentsProvider"]
    REG["FileViewerRouter\nDOCUMENT_THUMBNAIL_EXTENSIONS\nisDocumentThumbnailSupported()\ngetDocumentThumbnailCategory()"]
    PREF["ThumbnailPreferenceManager\nNetworkThumbnailPreferenceManager\nisDocumentThumbnailsEnabled() [default true]"]
    LCACHE["LocalThumbnailCacheManager\n(Semaphore 4, 512px WebP + Room DB)\n+ Vault Privacy Guard"]
    NCACHE["NetworkThumbnailCacheManager\n(Semaphore 3, 512px WebP + Room DB)\n64 KB stream (text/CSV) | 20 MB cap (binary)"]
    ENGINE["DocumentThumbnailRenderer\n(Stateless Dispatchers.IO + Negative Cache)"]
    PDF["PdfThumbnailHelper\n(PdfRenderer Page 0 — File & SAF Uri)"]
    OFFICE["OOXML / ODF Embedded Thumbnail Fast Path\n(docProps/thumbnail.* | Thumbnails/thumbnail.png)\n+ Canvas Page-1 Fallback (Word / Excel / PPT / Visio / RTF)"]
    EPUB["EPUB ZIP-Only Cover Extractor\n(container.xml -> OPF -> cover-image)\n+ Title/Author Cover Card Fallback"]
    TEXT["Bounded 8KB/64KB Text/MD/HTML/Code\nCanvas Page-1 Sheet Renderer"]

    UI --> REG
    UI --> PREF
    UI --> LCACHE
    UI --> NCACHE
    LCACHE --> ENGINE
    NCACHE --> ENGINE
    ENGINE --> PDF
    ENGINE --> OFFICE
    ENGINE --> EPUB
    ENGINE --> TEXT
```

### Key Architectural Decisions
1. **Single Canonical Registry in `FileViewerRouter`:**
   - Expose `DocumentThumbCategory` enum (`PDF`, `PRESENTATION`, `SPREADSHEET`, `WORD_DOC`, `EPUB`, `TEXT_PROSE`, `TEXT_CODE`) and `DOCUMENT_THUMBNAIL_EXTENSIONS`.
   - **Critical SVG guard:** `"svg"` is present in both `TEXT_EXTENSIONS` (`FileViewerRouter.kt:46`) and `IMAGE_EXTENSIONS`. `DOCUMENT_THUMBNAIL_EXTENSIONS` explicitly subtracts `IMAGE_EXTENSIONS` so SVG/SVGZ stay in the image pipeline and are never rendered as raw XML text.
   - `isDocumentThumbnailSupported(ext, fileName)` returns `true` for `ext.lowercase() in DOCUMENT_THUMBNAIL_EXTENSIONS` OR `isDotConfigFile(fileName)`.
   - Pure Kotlin helper (`DocumentThumbnailPolicy.kt` or pure companion methods without `android.util.Log`) so plain JUnit unit tests can verify every extension/category mapping cleanly without `isReturnDefaultValues = true`.
2. **Unified Stateless Renderer (`DocumentThumbnailRenderer.kt`):**
   - Renders every category off-thread (`Dispatchers.IO`) into a bounded `Bitmap` (max 512px on longest edge, `ARGB_8888`) with a subtle 1px frame border so white pages remain visually distinct in both Light Mode and Dark Mode.
   - **Negative Cache:** Bounded `ConcurrentHashMap<String, Long>` (max 512 entries, keyed by `path|lastModified|size`) records corrupt, encrypted, empty, or binary-`.dat` files so fast scrolling never repeatedly re-parses failing files.
   - **Embedded-First, Canvas-Fallback for Office/EPUB:**
     - OOXML (`.pptx`/`.docx`/`.xlsx`/`.vsdx` family): tries `docProps/thumbnail.jpeg` and `docProps/thumbnail.png` first (2-pass `inJustDecodeBounds` + `inSampleSize`).
     - ODF (`.odp`/`.fodp`/`.otp`): tries `Thumbnails/thumbnail.png` first.
     - EPUB (`.epub`): parses `META-INF/container.xml` -> `.opf` directly from `ZipFile` (no full archive extraction!) to decode the cover image; falls back to a styled book-cover card with `<dc:title>` and `<dc:creator>`.
     - Fallback Canvas renderers:
       - **Presentations:** 16:9 slide card with orange/accent header bar, Slide 1 title, bullet preview, and optional embedded first slide image (OOXML `ppt/slides/slide1.xml` + `ppt/media/*`, POI `HSLFSlideShow` for `.ppt`/`.pps`/`.pot`, ODF `content.xml`).
       - **Word / RTF / Visio:** Portrait white document sheet (3:4) with blue accent header strip, margins, heading + ~16 wrapped lines of Page 1 text (OOXML `word/document.xml` capped at 512 KB, POI `HWPFDocument`/`WordExtractor` for `.doc`/`.dot`, RTF control-word stripper, Visio `*page*.xml`), and crisp corner format pill (`DOCX`/`DOC`/`RTF`/`VSDX`).
       - **Spreadsheets / CSV:** Portrait/square white grid sheet with green Excel header bar, column header letters (`A..F`), row numbers (`1..14`), crisp light gridlines, and clipped cell values (streaming OOXML `xl/sharedStrings.xml` capped at 512 KB + `xl/worksheets/sheet1.xml`, POI `HSSFWorkbook` + `DataFormatter` for `.xls`/`.xlt`, bounded 16 KB CSV reader for `.csv`).
       - **Text / Markdown / HTML / Code / Config / Subtitles / UTF-8 DAT:** Reads at most 8 KB locally (or 64 KB head-only stream remotely). Rejects binary `.dat` (checks for NUL / high ratio of non-printable control bytes in first 4 KB). Prose (`txt`, `md`, `html`, `srt`, etc.) renders on a clean white document page (stripping `<style>`/`<script>`/HTML tags and simplifying Markdown headings/bullets); Code/Config (`kt`, `java`, `py`, `json`, `xml`, `yaml`, `sh`, `.env`, etc.) renders on a crisp tinted code-page card with monospace lines, subtle gutter, and extension badge.
3. **Vault & Private Path Privacy Guard (`LocalThumbnailCacheManager`):**
   - At the start of `getCachedThumbnailPath()`, `getThumbnail()`, and `generateAndCache()`, check `PlaybackResumePolicy.isPrivateOrVaultPath(file.absolutePath, context.filesDir.absolutePath, context.cacheDir.absolutePath)`.
   - If `true`, return `null` immediately — never write decrypted `vault_mirror/` or `vault/` thumbnails to `externalCacheDir/local_thumbnails` or `ufm_local_thumbnails.db`.
4. **Network & Cloud Bandwidth Protection (`NetworkThumbnailCacheManager`):**
   - **Text / Markdown / HTML / Code / Config / Subtitles / CSV:** Stream **at most 64 KB** from `client.openInputStream(effectivePath)` (within 15s timeout), close immediately, and pass to `DocumentThumbnailRenderer.renderFromTextBytes(...)` — even a 500 MB remote `.log` or `.csv` only downloads 64 KB.
   - **Binary / ZIP Documents (PDF, Office, EPUB, RTF, Visio):** Skip if `networkFile.size > 20L * 1024 * 1024` (20 MB cap); otherwise download to `context.cacheDir/temp_doc_thumb_<ts>.<ext>` (aborting early if stream exceeds 20 MB), render via `DocumentThumbnailRenderer.renderFromFile(...)`, and delete `tempFile` in `finally`.
5. **No New Activities — Existing Settings Activities Extended:**
   - Extend `LocalThumbnailSettingsActivity` and `NetworkThumbnailSettingsActivity` (and their Mobile + TV XML layouts) with a **Document Thumbnails** toggle card right below the master Enable card.
   - TV layouts use `selector_tv_card` / `TvFocusHelper` yellow focus highlight + dark text when focused, crisp white text on frosted glass when unfocused, and dim/disable cleanly when the master toggle is OFF.

---

## Files to Create

### 1. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DocumentThumbnailPolicy.kt` — Pure Extension & Category Classifier (Unit-Testable)
- **What:** Pure Kotlin (zero Android SDK / `android.util.Log` calls) policy object defining `DocumentThumbCategory`, `DOCUMENT_THUMBNAIL_EXTENSIONS`, `isDocumentThumbnailSupported(ext, fileName)`, `getCategory(ext, fileName)`, `isHeadStreamableText(ext, fileName)`, `MAX_REMOTE_BINARY_DOC_BYTES = 20L * 1024 * 1024`, `MAX_REMOTE_TEXT_BYTES = 64 * 1024`, and `isLikelyBinaryData(bytes)`.
- **Key details:** Referenced by `FileViewerRouter`, `DocumentThumbnailRenderer`, `LocalThumbnailCacheManager`, `NetworkThumbnailCacheManager`, and all adapters; directly unit-tested by plain JUnit.

### 2. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DocumentThumbnailRenderer.kt` — Unified First-Page Document Thumbnail Engine
- **What:** Stateless `Dispatchers.IO` renderer producing bounded `Bitmap`s (max 512px) for PDF, Presentations, Word/RTF/Visio, Spreadsheets/CSV, EPUB, and Text/Markdown/HTML/Code/Config/Subtitles/DAT.
- **Key details:**
  - `suspend fun renderFromFile(file: File, extension: String, maxSizePx: Int = 512): Bitmap?`
  - `suspend fun renderFromSafUri(context: Context, uri: Uri, fileName: String, extension: String, maxSizePx: Int = 512): Bitmap?`
  - `fun renderFromTextBytes(bytes: ByteArray, fileName: String, extension: String, maxSizePx: Int = 512): Bitmap?`
  - `fun clearNegativeCache()`
  - Strict resource cleanup (`use` / `finally`), XML entry read cap (`512 KB`), 2-pass `BitmapFactory` `inSampleSize` decoding, subtle 1px frame border for Light/Dark contrast.

### 3. `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/DocumentThumbnailPolicyTest.kt` — Plain JUnit Unit Tests
- **What:** Verifies extension classification across all 7 categories, verifies `svg`/`svgz`/archives/torrents/images/videos/audio/APKs are excluded, verifies dot-config files (`.gitignore`, `.env.local`), verifies head-streamable text/CSV classification, and verifies binary `.dat` detection.

---

## Files to Modify (Grouped by Non-Overlapping Parallel Execution Tracks)

### Setup & Foundation
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/FileViewerRouter.kt`** (`L41-190`)
  - Expose `DOCUMENT_THUMBNAIL_EXTENSIONS`, `isDocumentThumbnailSupported(ext, fileName)`, and `getDocumentThumbnailCategory(ext, fileName)` delegating to `DocumentThumbnailPolicy`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThumbnailPreferenceManager.kt`** (`L19-35`)
  - Add `KEY_DOCUMENT_THUMBNAILS = "show_document_thumbnails"`, `isDocumentThumbnailsEnabled(context): Boolean` (default `true`), `setDocumentThumbnailsEnabled(context, enabled: Boolean)`, and `isDocumentThumbnailsActive(context): Boolean`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailPreferenceManager.kt`** (`L11-28`)
  - Add `KEY_DOCUMENT_THUMBNAILS_ENABLED = "network_document_thumbnails_enabled"`, `isDocumentThumbnailsEnabled(context): Boolean` (default `true`), `setDocumentThumbnailsEnabled(context, enabled: Boolean)`, and `isDocumentThumbnailsActive(context): Boolean`.
- **`app/src/main/res/values/strings.xml`**
  - Add translatable strings: `lt_doc_thumbnails_title`, `lt_doc_thumbnails_desc`, `nt_doc_thumbnails_title`, `nt_doc_thumbnails_desc`. (No existing strings modified; run `python -u translate_strings.py verify` as final implementation step.)

### Track A — PDF & Document Renderer Engine
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/PdfThumbnailHelper.kt`** (`L17-78`)
  - Add `renderFirstPageBitmap(file: File, maxSizePx: Int = 512): Bitmap?` and `renderFirstPageBitmap(context: Context, uri: Uri, maxSizePx: Int = 512): Bitmap?` (using `contentResolver.openFileDescriptor(uri, "r")`) returning an uncached `Bitmap` for disk cache managers, preserving existing `loadFirstPageThumbnail()` for `CustomCanvasCardBinder`.
- Create `DocumentThumbnailPolicy.kt`, `DocumentThumbnailRenderer.kt`, and `DocumentThumbnailPolicyTest.kt`.

### Track B — Local, SAF, Vault Guard & Local Adapter Integration
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocalThumbnailCacheManager.kt`** (`L120-140, L185-430`)
  - Add Vault privacy guard (`PlaybackResumePolicy.isPrivateOrVaultPath(...)`) at entry of `getCachedThumbnailPath()`, `getThumbnail()`, and `generateAndCache()`.
  - Add `isDoc = FileViewerRouter.isDocumentThumbnailSupported(ext, file.name) && (force || ThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context))` to eligibility gating (`L258-264`).
  - Route `isDoc` to `DocumentThumbnailRenderer.renderFromSafUri(...)` (when `isSaf && safDocUri != null`) or `DocumentThumbnailRenderer.renderFromFile(...)`, then scale/compress to 512px WebP and persist in `ufm_local_thumbnails.db`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt`** (`L1308-1313, L1346-1351, L1611-1617, L2053-2735`)
  - Add `isDoc = FileViewerRouter.isDocumentThumbnailSupported(ext, item.name) && ThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context)` to both `loadListThumbnail()` and `loadThumbnail()` (grid/TV) eligibility checks and Coil display paths, with clean icon fallback when `null`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/HomeRecentThumbnailLoader.kt`** (`L89-125`)
  - Include `isDoc` alongside `isImage || isVideo || isAudio || isApk` so Home Recents loads cached/generated document thumbnails.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinAdapter.kt`** (`L323-425`)
  - Include `isDoc` for local (`LocalThumbnailCacheManager`) and network (`NetworkThumbnailCacheManager`) deleted documents.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/SafPickerActivity.kt`** (`L820-910`)
  - Include `isDoc` in `canShowThumb` and `loadThumbnail()` for both local and network items.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/UfmDocumentsProvider.kt`** (`L219-223, L741-842, L1178-1295, L1367-1371`)
  - Advertise `FLAG_SUPPORTS_THUMBNAIL` for `isDocumentThumbnailSupported(ext)` and serve cached/generated document thumbnails in `openLocalDocumentThumbnail` / `openNetworkDocumentThumbnail`.

### Track C — Network & Cloud Storage Integration
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailCacheManager.kt`** (`L248-670`)
  - Add `isDoc = FileViewerRouter.isDocumentThumbnailSupported(ext, networkFile.name) && (force || NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context))` to eligibility gating (`L248-254`).
  - Add fast head-only stream branch (<= 64 KB) for `DocumentThumbnailPolicy.isHeadStreamableText(ext, networkFile.name)` calling `DocumentThumbnailRenderer.renderFromTextBytes(...)`.
  - Add bounded temp-file branch (<= 20 MB cap, aborted early if stream exceeds 20 MB, deleted in `finally`) for binary/ZIP documents calling `DocumentThumbnailRenderer.renderFromFile(...)`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkFileAdapter.kt`** (`L953-957, L1233-1237, L1518-1522`)
  - Include `isDoc = FileViewerRouter.isDocumentThumbnailSupported(ext, file.name) && NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context)` in thumbnail-eligibility checks across Standalone, Tabbed, and Twin Window (Mobile & TV).

### Track D — Thumbnail Settings UI (Mobile & Android TV)
- **`app/src/main/res/layout/activity_local_thumbnails.xml`** & **`activity_local_thumbnails_tv.xml`**
  - Add `cardDocumentThumbnails` + `switchDocumentThumbnails` card directly below `cardEnable`, matching Mobile glass card (`@color/mobile_glass_card`, `@drawable/bg_btn_icon_frosted`, `ic_file_text` or `ic_document`) and TV glass card (`@drawable/selector_tv_card`, `@color/tv_glass_white_10`, `@color/tv_text_primary`, `@color/tv_text_secondary`).
- **`app/src/main/res/layout/activity_network_thumbnails.xml`** & **`activity_network_thumbnails_tv.xml`**
  - Add matching `cardDocumentThumbnails` + `switchDocumentThumbnails` card directly below `cardEnable`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocalThumbnailSettingsActivity.kt`**
  - Wire `cardDocumentThumbnails` + `switchDocumentThumbnails` to `ThumbnailPreferenceManager.isDocumentThumbnailsEnabled` / `setDocumentThumbnailsEnabled`, dim/disable when master `switchEnable` is OFF, and attach TV yellow focus + Colorblind Palette styling via `TvFocusHelper`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailSettingsActivity.kt`**
  - Wire `cardDocumentThumbnails` + `switchDocumentThumbnails` to `NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled` / `setDocumentThumbnailsEnabled`, dim/disable when master `switchEnable` is OFF, and attach TV yellow focus + Colorblind Palette styling via `TvFocusHelper`.

---

## Data Model
- **Room Databases (`ufm_local_thumbnails.db`, `ufm_network_thumbnails.db`):** **Zero schema changes** — document thumbnails store their MD5-hashed `.webp` cache path, `lastModified`, and `fileSize` in the exact same `LocalThumbnailEntity` / `NetworkThumbnailEntity` tables as media thumbnails.
- **SharedPreferences:**
  - `"thumbnail_prefs"` -> new boolean key `"show_document_thumbnails"` (default `true`). Automatically covered by `SettingsBackupManager` (`L317, L762`) with zero backup version bump.
  - `"network_thumbnail_prefs"` -> new boolean key `"network_document_thumbnails_enabled"` (default `true`). Automatically covered by `SettingsBackupManager` (`L318, L765`) with zero backup version bump.

---

## Dependencies
- **Zero new third-party dependencies.**
- Reuses existing bundled libraries:
  - Android platform `android.graphics.pdf.PdfRenderer` & `android.graphics.Canvas`
  - `java.util.zip.ZipFile` / `ZipInputStream` (OOXML, ODF, EPUB)
  - `org.apache.poi:poi:3.17` & `org.apache.poi:poi-scratchpad:3.17` (legacy `.doc`, `.dot`, `.xls`, `.xlt`, `.ppt`, `.pps`, `.pot`)
  - Coil 3 (displaying cached WebP thumbnails)
- **R8 Impact:** Zero new ProGuard/R8 rules needed; existing surgical POI rules (`app/proguard-rules.pro:38-60`) already cover `HWPFDocument`, `HSSFWorkbook`, and `HSLFSlideShow`.

---

## Test Plan
1. **Unit Tests (Plain JUnit):**
   - Run `./gradlew testGoogleMobileDebugUnitTest` covering new `DocumentThumbnailPolicyTest` and existing `ThumbnailCacheManagerTest`.
2. **Build Verification:**
   - Run `./gradlew assembleGoogleMobileDebug assembleGoogleTvDebug assembleFossMobileDebug` (and verify zero compilation/lint/resource issues across flavours).
3. **Translation Sync:**
   - Run `python -u translate_strings.py verify` after adding strings to `app/src/main/res/values/strings.xml`.
4. **Device / Manual Verification (in `/test`):**
   - Local & SAF folders with PDF, DOCX, DOC, RTF, VSDX, XLSX, XLS, CSV, PPTX, PPT, ODP, EPUB, TXT, MD, HTML, JSON, KT, SRT, `.gitignore`, ZIP, RAR, TORRENT across List, Compact, Grid, Grid Overlay, and TV layouts (Standalone, Tabbed, Twin Window, Search, Full Recents, Home Recents, Recycle Bin, SAF Picker).
   - Network/Cloud share (SMB/WebDAV/Drive/RClone): verify <20 MB documents render, >20 MB binary documents skip cleanly, and large remote `.log`/`.csv` files render via 64 KB head-only stream.
   - Corrupt/password-protected PDF & Office files: verify graceful icon fallback + negative cache.
   - Vault browsing: verify zero `.webp` files or Room rows created under `local_thumbnails` for `vault_mirror/`.
   - Local & Network Thumbnail Settings on Mobile & Android TV: verify Document Thumbnails toggle, master-toggle dimming, TV yellow focus / crisp white unfocused text, and Settings Backup/Restore round-trip.

---

## Risks & Mitigations
- **Risk: OOM or sluggish scrolling on huge XML/Office files (e.g., 50 MB `sharedStrings.xml` or huge embedded PNG in PPTX/EPUB)** -> **Mitigation:** Cap XML entry reads at 512 KB, decode embedded images with two-pass `inJustDecodeBounds` + `inSampleSize` (max 512px), bound concurrency with existing `Semaphore(4)` / `Semaphore(3)`, and persist results as WebP so each document is parsed only once per modification.
- **Risk: SVG files hijacked as text thumbnails because `"svg"` is in `TEXT_EXTENSIONS`** -> **Mitigation:** `DocumentThumbnailPolicy.DOCUMENT_THUMBNAIL_EXTENSIONS` explicitly subtracts `IMAGE_EXTENSIONS`, verified by unit test.
- **Risk: Corrupt/encrypted documents re-parsed on every scroll** -> **Mitigation:** Bounded 512-entry in-memory negative cache keyed by `path|lastModified|size`.
- **Risk: Decrypted Vault thumbnails leaking to external/public cache** -> **Mitigation:** Explicit `PlaybackResumePolicy.isPrivateOrVaultPath(...)` guard in `LocalThumbnailCacheManager` before any read/write.
- **Risk: Large remote documents saturating bandwidth on SMB/Cloud/RClone** -> **Mitigation:** Strict 64 KB head-only stream for text/code/CSV and 20 MB hard cap (checked on metadata AND stream byte count) for binary/ZIP documents, with `finally` temp-file cleanup.
