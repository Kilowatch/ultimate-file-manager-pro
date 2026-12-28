# Task List: First-Page Document & Openable File Thumbnails

## Setup
- [x] [T001] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DocumentThumbnailPolicy.kt` — Pure Kotlin extension/category classifier (`DocumentThumbCategory`, `DOCUMENT_THUMBNAIL_EXTENSIONS` excluding `IMAGE_EXTENSIONS` so `svg` stays in the image pipeline, `isDocumentThumbnailSupported`, `getCategory`, `isHeadStreamableText`, `isLikelyBinaryData`, remote size caps `20 MB` binary / `64 KB` text) with zero `android.util.Log` calls so plain JUnit tests run cleanly
- [x] [T002] Add translatable Document Thumbnails settings strings (`lt_doc_thumbnails_title`, `lt_doc_thumbnails_desc`, `nt_doc_thumbnails_title`, `nt_doc_thumbnails_desc`) to `app/src/main/res/values/strings.xml`

## Foundation
- [x] [T003] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/FileViewerRouter.kt` — Expose `DOCUMENT_THUMBNAIL_EXTENSIONS`, `isDocumentThumbnailSupported(ext, fileName)`, and `getDocumentThumbnailCategory(ext, fileName)` delegating to `DocumentThumbnailPolicy`
- [x] [T004] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThumbnailPreferenceManager.kt` and `NetworkThumbnailPreferenceManager.kt` — Add `isDocumentThumbnailsEnabled` / `setDocumentThumbnailsEnabled` (default `true`) and `isDocumentThumbnailsActive` helpers in `"thumbnail_prefs"` (`show_document_thumbnails`) and `"network_thumbnail_prefs"` (`network_document_thumbnails_enabled`) — automatically included in `SettingsBackupManager` with zero backup version bump

## Feature Implementation

### Track A — Document & Readable File First-Page Renderer Engine
> **Owned files:** `viewer/PdfThumbnailHelper.kt`, `viewer/DocumentThumbnailRenderer.kt`, `test/.../viewer/DocumentThumbnailPolicyTest.kt`
- [x] [T005] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/PdfThumbnailHelper.kt` — Add uncached `renderFirstPageBitmap(file: File, maxSizePx: Int = 512)` and SAF `renderFirstPageBitmap(context: Context, uri: Uri, maxSizePx: Int = 512)` (via `contentResolver.openFileDescriptor(uri, "r")`) with white page fill, subtle 1px edge border, and full descriptor cleanup in `finally`
- [x] [T006] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DocumentThumbnailRenderer.kt` — Implement stateless `Dispatchers.IO` renderer with bounded 512-entry negative cache, 512 KB XML read cap, two-pass `inSampleSize` decoding, clean PNG-like full-bleed visuals (no corner text badge overlay, subtle 1px border on light pages):
  - PDF (`PdfThumbnailHelper.renderFirstPageBitmap`)
  - Presentations (`.pptx`/`.pptm`/`.ppsx`/`.potx`/`.potm`/`.ppt`/`.pps`/`.pot`/`.odp`/`.fodp`/`.otp`: embedded `docProps/thumbnail.*` or `Thumbnails/thumbnail.png` fast path -> 16:9 Slide 1 Canvas card fallback via OOXML/POI `HSLFSlideShow`/ODF)
  - Word/RTF/Visio (`.docx`/`.docm`/`.dotx`/`.dotm`/`.doc`/`.dot`/`.rtf`/`.vsdx`: embedded `docProps/thumbnail.*` fast path -> white portrait Page 1 Canvas sheet fallback via OOXML/POI `HWPFDocument`/RTF strip/Visio XML)
  - Spreadsheets/CSV (`.xlsx`/`.xlsm`/`.xltx`/`.xltm`/`.xls`/`.xlt`/`.xlsb`/`.csv`: embedded `docProps/thumbnail.*` fast path -> Sheet 1 miniature grid Canvas fallback via streaming OOXML/POI `HSSFWorkbook`/bounded 16 KB CSV)
  - EPUB (`.epub`: direct `ZipFile` OPF cover extraction without full archive unpacking -> Title/Author cover card fallback)
  - Text/Markdown/HTML/Subtitles/UTF-8 DAT (8 KB local / 64 KB remote bounded read -> clean white prose page) & Code/Config/JSON/XML/YAML/Shell/dotfiles (dark IDE-style slate code card with light monospace text and line-number gutter; reject binary `.dat`)
- [x] [T007] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/DocumentThumbnailPolicyTest.kt` — Plain JUnit unit tests covering all 7 document categories, SVG/archive/torrent/media exclusions, dot-config files, head-streamable text/CSV rules, and binary `.dat` detection

### Track B — Local, SAF, Vault Guard & Browser Adapter Integration
> **Owned files:** `settings/LocalThumbnailCacheManager.kt`, `storage/FileAdapter.kt`, `storage/recents/HomeRecentThumbnailLoader.kt`, `recycle/RecycleBinAdapter.kt`, `ui/SafPickerActivity.kt`, `storage/UfmDocumentsProvider.kt`
- [x] [T008] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocalThumbnailCacheManager.kt` — Add `PlaybackResumePolicy.isPrivateOrVaultPath(...)` guard in `getCachedThumbnailPath()`, `getThumbnail()`, and `generateAndCache()` so decrypted `vault_mirror/` files never touch disk cache or Room DB; wire `isDoc` generation via `DocumentThumbnailRenderer.renderFromSafUri` / `renderFromFile` into the 512px WebP + Room cache pipeline
- [x] [T009] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt` — Add Vault privacy bypass (`PlaybackResumePolicy.isPrivateOrVaultPath`) so Vault files show generic icons only; enable `isDoc` thumbnail gating in both `loadListThumbnail()` and `loadThumbnail()` (List, Compact, Grid, Grid Overlay, and TV layouts across Standalone, Tabbed, Twin Window, Search, and Full Recents)
- [x] [T010] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/HomeRecentThumbnailLoader.kt`, `recycle/RecycleBinAdapter.kt`, `ui/SafPickerActivity.kt`, and `storage/UfmDocumentsProvider.kt` — Include `isDoc` in thumbnail eligibility checks and `FLAG_SUPPORTS_THUMBNAIL` / `openDocumentThumbnail` serving for both local and network documents

### Track C — Network & Cloud Storage Integration
> **Owned files:** `settings/NetworkThumbnailCacheManager.kt`, `network/NetworkFileAdapter.kt`
- [x] [T011] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailCacheManager.kt` — Add `isDoc` eligibility gating (`isDocumentThumbnailSupported` && `isDocumentThumbnailsEnabled`), implement 64 KB head-only stream fast path for remote text/code/CSV via `DocumentThumbnailRenderer.renderFromTextBytes`, and implement 20 MB bounded temp-file path (aborting if stream exceeds 20 MB, deleting temp file in `finally`) for remote PDF/Office/EPUB/RTF/Visio documents
- [x] [T012] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkFileAdapter.kt` — Include `isDoc` (`isDocumentThumbnailSupported` && `NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled`) in thumbnail eligibility and display paths across Standalone, Tabbed, and Twin Window (Mobile & TV)

### Track D — Thumbnail Settings UI (Mobile & Android TV)
> **Owned files:** `settings/LocalThumbnailSettingsActivity.kt`, `settings/NetworkThumbnailSettingsActivity.kt`, `res/layout/activity_local_thumbnails.xml`, `res/layout/activity_local_thumbnails_tv.xml`, `res/layout/activity_network_thumbnails.xml`, `res/layout/activity_network_thumbnails_tv.xml`
- [x] [T013] Update `activity_local_thumbnails.xml`, `activity_local_thumbnails_tv.xml`, and `LocalThumbnailSettingsActivity.kt` — Add `cardDocumentThumbnails` + `switchDocumentThumbnails` below `cardEnable`, wired to `ThumbnailPreferenceManager.isDocumentThumbnailsEnabled` / `setDocumentThumbnailsEnabled` (without purging cached WebPs on toggle OFF), dimmed/disabled when master toggle is OFF, with full TV yellow D-pad focus + crisp white unfocused readability (`TvFocusHelper` + Colorblind Palette)
- [x] [T014] Update `activity_network_thumbnails.xml`, `activity_network_thumbnails_tv.xml`, and `NetworkThumbnailSettingsActivity.kt` — Add matching `cardDocumentThumbnails` + `switchDocumentThumbnails` below `cardEnable`, wired to `NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled` / `setDocumentThumbnailsEnabled`, dimmed/disabled when master toggle is OFF, with full TV yellow D-pad focus + crisp white unfocused readability (`TvFocusHelper` + Colorblind Palette)

## Code Review
- [x] [T015] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval)

## Polish & Testing
- [x] [T016] Run unit tests (`./gradlew testMobileGoogleDebugUnitTest`) and verify all tests in `DocumentThumbnailPolicyTest` and `ThumbnailCacheManagerTest` pass
- [x] [T017] Run build verification (`./gradlew assembleMobileGoogleDebug`) and confirm clean compilation with zero errors
- [x] [T018] Update `CHANGELOG.md` with a single batched entry under the current top version header (no version bump)
- [x] [T019] Run `python -u translate_strings.py verify` to sync new English strings across all locale `strings.xml` files
- [x] [T020] Stage all feature changes (excluding unrelated dirty submodules) and make a git commit
- [ ] [T021] Run `/reddit` (producing `.plans/reddit-post.md`) — pre-approved; do not pause for approval
