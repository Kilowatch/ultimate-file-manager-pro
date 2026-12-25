# Implementation Plan: Tools Hub with Search Bar & Media/Document Tool Suite (Issue #98)

## Goals
Deliver all success criteria defined in [spec.md](file:///F:/Share/UFM/.plans/spec.md):
1. A unified **Tools Hub** (`ToolsHubActivity`) with instant search and category filtering, accessible from a hideable/reorderable Main Menu **Tools** tile and from all 4 browser implementations (`FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, `NetworkBrowserFragment`) across Standalone, Tabbed, and Twin Window modes.
2. Zero duplication of existing UFM tools: wire existing tools (`ImageCompressActivity`, `ExifToolsActivity`, `DocumentScannerActivity`, `GifCreatorActivity`, `FFmpegMediaHelper`/`MediaOperationWorker`, `StorageAnalyzer`, `Vault`, `Checksum`) directly into the Hub and extend them where partial.
3. Implement all **36 tools** from Issue #98 (14 PDF, 8 Image, 7 Video, 7 Audio) across **5 sequential milestones**, running **100% offline** with open-source, pre-bundled engines/models across **Google Play**, **Amazon Appstore**, and **FOSS** flavours.
4. Full **Mobile + Android TV** dual-layout support complying with `UFMStandard`, `attachBaseContext`, `EdgeToEdge`, and Android TV 3-state D-pad focus/selected/unfocused & Colorblind Palette standards.

---

## Architecture Overview

```mermaid
flowchart TD
    MM["Main Menu Tile<br/>(StorageBrowserActivity)"] --> HUB["ToolsHubActivity<br/>(Search + Category Chips + Grid)"]
    FB["4 Browsers (Standalone / Tab / Twin)<br/>FileBrowserActivity/Fragment<br/>NetworkBrowserActivity/Fragment"] --> HUB
    HUB --> CAT["ToolCatalog & ToolSearchEngine<br/>(Pure Kotlin, Unit-Tested)"]
    HUB --> PICK["Unified File / Output Picker<br/>(Local, SAF, Network Staging)"]

    PICK --> P1["Existing & Extended Tools<br/>ImageCompress, ExifTools, PdfConverter,<br/>DocumentScanner, GifCreator, FFmpeg"]
    PICK --> P2["PDF Engine (PDFBox + PdfRenderer<br/>+ Direct OOXML + CommonMark + Tesseract)"]
    PICK --> P3["Image Engine (Bitmap/Canvas + ZXing<br/>+ Tesseract + ONNX U2-Net-P)"]
    PICK --> P4["Video Engine (FFmpeg libavfilter<br/>+ MediaCodec/Media3 Transformer)"]
    PICK --> P5["Audio Engine (FFmpeg libavfilter<br/>+ LAME MP3 + RNNoise C/JNI)"]

    P2 & P3 & P4 & P5 --> WORK["Background WorkManager / Coroutine<br/>Progress + Cancellation + Temp Cleanup"]
```

### Key Architectural Decisions
1. **Phased Delivery in Modular `tools/` Package:**
   - All new Hub and tool-specific code lives under `za.kilowatch.ultimatefilemanager.tools` (`hub/`, `pdf/`, `image/`, `video/`, `audio/`, `common/`) to keep existing packages clean.
   - **Phase 1** ships the Tools Hub, search bar, Main Menu tile, 4-browser entry points, wiring of existing tools, and 4 targeted extensions (Exact-Size Compression, Multi-Image PDF, Standalone Lock/Unlock PDF, Video-to-MP3 / Multi-Format Audio Conversion).
   - **Phases 2–5** deliver net-new PDF, Image, Video, and Audio tools sequentially, each plugging into the same `ToolCatalog`, `ToolFileStagingHelper` (local/SAF/network staging + cleanup), and `ToolOperationWorker` (determinate progress + cooperative cancellation).
2. **Zero-Proprietary, Pre-Bundled Offline Engines (All Flavours):**
   - **FFmpeg 8.1.2 `libavfilter.so` (Already Bundled!):** `app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/libavfilter.so` is already present with `scale`, `fps`, `palettegen`, `paletteuse`, `crop`, `transpose`, `hflip`, `vflip`, `rotate`, `overlay`, `setpts`, `volume`, `loudnorm`, `atempo`, `afade`, `amix`, `concat`, `silenceremove`, `asetrate`. Linking `libavfilter` in `app/src/main/cpp/CMakeLists.txt` and calling `av_jni_set_java_vm(vm, NULL)` in `ffmpeg_jni.c` (`JNI_OnLoad`) unlocks native filtergraphs and MediaCodec H.264/HEVC encoding with zero new video `.so` bloat.
   - **MP3 Encoding (`libmp3lame` via CMake):** Bundled `libavcodec.so` omits LAME (`ff_mp3_encoder`). We compile LGPL `libmp3lame` as a small static C library under `app/src/main/cpp/lame/` (matching `libnfs`/`libraw`, 16 KB aligned `-Wl,-z,max-page-size=16384`) for `Video to MP3` and `Convert Audio -> MP3`.
   - **Voice Noise Removal (`RNNoise` via CMake):** Compile BSD-3-Clause `rnnoise` under `app/src/main/cpp/rnnoise/` (~100 KB, pre-bundled weights compiled in C, 48 kHz real-time neural speech denoising, 16 KB aligned).
   - **OCR (Searchable PDF + Copy Text from Image):** `cz.adaptech.tesseract4android:tesseract4android:4.9.0` (Apache 2.0) + pre-bundled `app/src/main/assets/tessdata/eng.traineddata` (fast English model, ~4 MB, extracted once to `filesDir/tessdata/`).
   - **Image Background Removal:** `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` (MIT) + pre-bundled Apache-2.0 `u2netp.onnx` (~4.7 MB) in `app/src/main/assets/models/u2netp.onnx`.
   - **QR Code Decoding in Photos:** Uses already-bundled `com.google.zxing:core:3.5.4` (`MultiFormatReader` + `RGBLuminanceSource` + `HybridBinarizer`) — zero new dependencies.
   - **PDF ↔ Word & Markdown → PDF:** PDFBox (`2.0.27.0`, already bundled) + direct ZIP/XML `.docx` reader/writer (matching existing `app/build.gradle.kts:398` convention) + Apache POI `3.17` (already bundled for legacy `.doc`) + `org.commonmark:commonmark:0.33.0` (BSD-2-Clause) + offline styled HTML/Canvas/PDFBox rendering.
3. **Cooperative Cancellation & Determinate Progress in Native Media Ops:**
   - Extend `ffmpeg_jni.c` with a JNI progress/cancellation callback (`AtomicBoolean` cancel check inside `av_read_frame` / filtergraph loops + progress percentage callback) so `MediaOperationWorker` and `ToolOperationWorker` report determinate progress and cancel cleanly while deleting partial temp outputs.
4. **Unified Dual-Layout & UFMStandard Compliance:**
   - Every new Activity is **one Kotlin class** with **two layouts** (`res/layout/activity_<name>.xml` and `res/layout/activity_<name>_tv.xml`), overrides `attachBaseContext` (`LocaleHelper.wrap(newBase)`), calls `enableEdgeToEdge()`, applies window insets, and adheres to `UFMStandard` (56dp mobile frosted squircle / 72dp TV header; glass cards; custom spinners; fading vertical scrollbars; TV 3-state focus/selected/unfocused selectors respecting `ColorblindPalette`).
   - Touch-heavy interactive editors (e.g., Freehand PDF Sign) provide D-pad fallback controls (placement via D-pad arrows + saved signature stamp) or clearly badge mobile-optimized controls on TV.

---

## Files to Create

### Phase 1 — Tools Hub, Search Bar & Shared Infrastructure

#### Pure-Kotlin Models & Search Logic (Plain-JUnit testable — zero `android.util.Log`)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/model/ToolModels.kt`**
  - **What:** `ToolCategory` enum (`PDF`, `IMAGE`, `VIDEO`, `AUDIO`, `UTILITY`), `ToolId` enum (all 36 Issue #98 tools + existing UFM utilities), `ToolInputMode` (`NONE`, `SINGLE_FILE`, `MULTI_FILE`), `ToolDefinition` data class (id, titleRes, subtitleRes, iconRes, category, keywordsRes, inputMode, allowedExtensions, tvSupported, phase).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/model/ToolCatalog.kt`**
  - **What:** Canonical registry of all Tools Hub entries (avoiding duplicates between the 4 primary categories and existing utilities).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/model/ToolSearchEngine.kt`**
  - **What:** Pure-Kotlin live search & category filter engine matching tool name, subtitle, category, and localized keyword aliases with relevance ranking (prefix > title contains > keyword match).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/model/TargetSizeCalculator.kt`**
  - **What:** Pure-Kotlin binary-search quality & downscale factor helper for `Compress to Exact Size`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/model/PdfPageRangeParser.kt`**
  - **What:** Pure-Kotlin parser/validator for page ranges (`1-3, 5, 7-10`, split-every-N) with deduplication and bounds checking.

#### Tools Hub UI & File Staging
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/hub/ToolsHubActivity.kt`**
  - **What:** Single Activity (mobile + TV layouts) hosting the pinned search bar (`activity_settings.xml` / `activity_settings_tv.xml` pattern), category filter chips (`All`, `PDF`, `Image`, `Video`, `Audio`, `Utilities`), sectioned `RecyclerView` grid, empty search state with "Clear Search" button, and optional pre-selected file paths passed from File Browser (`EXTRA_PRESELECTED_PATHS`, `EXTRA_SOURCE_SHARE_ID`, `EXTRA_SOURCE_NET_PATH`).
  - **Key details:** Overrides `attachBaseContext` (`LocaleHelper.wrap`), calls `enableEdgeToEdge()`, wires `ColorblindPalette` on TV focus/selected states, launches existing Activities directly or opens the unified file picker first.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/hub/ToolsHubAdapter.kt`**
  - **What:** Multi-view-type `RecyclerView.Adapter` for sticky/section headers and tool cards (mobile glass card + TV focusable `selector_tv_card` tile).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolFileStagingHelper.kt`**
  - **What:** Shared helper for resolving Local, SAF, and Network/Cloud input files to local readable paths, checking free space (`StatFs`), writing outputs back to Local/SAF/Network destinations with collision-safe auto-suffixing, notifying `MediaScannerNotifier`, and cleaning up temp staging directories on completion/cancellation.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolOperationWorker.kt`**
  - **What:** Foreground `CoroutineWorker` with determinate progress (`setProgress`), notification updates, cooperative cancellation (`AtomicBoolean`), and automatic temp file cleanup.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolPreferencesManager.kt`**
  - **What:** Optional `tools_hub_prefs` storing recent tool IDs (max 6) for quick access; registered in `SettingsBackupManager.kt`.
- **Layouts & Drawables (Phase 1):**
  - `app/src/main/res/layout/activity_tools_hub.xml` & `app/src/main/res/layout/activity_tools_hub_tv.xml`
  - `app/src/main/res/layout/item_tool_card.xml` & `app/src/main/res/layout/item_tool_card_tv.xml`
  - `app/src/main/res/layout/item_tool_section_header.xml` & `app/src/main/res/layout/item_tool_section_header_tv.xml`
  - `app/src/main/res/drawable/ic_tools_hub.xml` (Main Menu tile & toolbar icon — registered in all 6–7 icon checklist locations)

#### Phase 1 Extended Tool Screens
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfLockUnlockActivity.kt`** (+ `activity_pdf_lock_unlock.xml` & `activity_pdf_lock_unlock_tv.xml`)
  - **What:** Standalone Lock / Unlock existing PDF tool using `PdfConverter.lockPdf` / `PdfConverter.unlockPdf`, password confirmation, and folder picker output.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/audio/AudioConvertActivity.kt`** (+ `activity_audio_convert.xml` & `activity_audio_convert_tv.xml`)
  - **What:** Unified **Video to MP3** & **Convert Audio** screen (format selector: MP3, AAC/M4A, WAV, FLAC, OGG/Opus; bitrate selector: 128/192/256/320 kbps; output folder picker; runs via `ToolOperationWorker`).
- **Native LAME MP3 Encoder (Phase 1):**
  - `app/src/main/cpp/lame/` (LGPL `libmp3lame` C sources) + `app/src/main/cpp/lame_jni.c` (PCM → MP3 encoder invoked from `ffmpeg_jni.c` or Kotlin).

---

### Phase 2 — PDF Tool Suite (12 Net-New Tools)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfToolboxEngine.kt`**
  - **What:** Pure engine wrapping PDFBox + `PdfRenderer` + Direct OOXML ZIP/XML + Apache POI `3.17` + CommonMark + Tesseract OCR for:
    - `mergePdfs(inputs, output, onProgress, cancelled)`
    - `splitPdf(input, ranges, outputDir, onProgress, cancelled)`
    - `pdfToImages(input, outputDir, format, dpi, pages, onProgress, cancelled)`
    - `watermarkPdf(input, output, config, onProgress, cancelled)` (text or image, opacity, angle, tiled/center/corner)
    - `cropPdfMargins(input, output, insetsPt, pages, onProgress, cancelled)` (adjusts `PDRectangle` CropBox/MediaBox)
    - `detectBlankPages(input, threshold, onProgress, cancelled)` & `removePages(input, pagesToRemove, output)`
    - `extractImagesFromPdf(input, outputDir, onProgress, cancelled)` (iterates `PDResources.xObjectNames` `PDImageXObject`)
    - `pdfToDocx(input, output, onProgress, cancelled)` (PDFBox `PDFTextStripper` + embedded image extraction → clean WordprocessingML `.docx` ZIP)
    - `wordToPdf(input, output, onProgress, cancelled)` (`.docx` ZIP/XML & `.doc` POI → styled HTML → offline PDF rendering)
    - `markdownToPdf(input, output, onProgress, cancelled)` (CommonMark AST → styled HTML → offline PDF rendering)
    - `makeSearchablePdf(input, output, onProgress, cancelled)` (renders page bitmap → Tesseract word bounding boxes → invisible `RenderingMode.NEITHER` text layer overlaid on original page via PDFBox)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfEditSignActivity.kt`** (+ `activity_pdf_edit_sign.xml` & `activity_pdf_edit_sign_tv.xml`)
  - **What:** Interactive PDF page viewer with AcroForm field filling (`PDAcroForm`), text/date stamp placement, freehand signature pad (`SignaturePadView.kt`) + saved signature reuse, and flatten/save.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfMergeSplitActivity.kt`** (+ `activity_pdf_merge_split.xml` & `activity_pdf_merge_split_tv.xml`)
  - **What:** Drag-to-reorder Merge PDFs mode + Split PDF mode (custom ranges, every N pages, extract all pages).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfPageToolsActivity.kt`** (+ `activity_pdf_page_tools.xml` & `activity_pdf_page_tools_tv.xml`)
  - **What:** Multi-mode activity covering Watermark PDF, Crop PDF Margins (with visual margin preview), Remove Blank Pages (with sensitivity slider & flagged-page thumbnails), PDF to Images, Extract Images, Searchable OCR PDF, PDF to Word, Word to PDF, and Markdown to PDF — keeping Activity count lean while giving each tool tailored UFMStandard controls.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/ocr/OfflineOcrEngine.kt`**
  - **What:** Thread-safe wrapper around `Tesseract4Android` (`TessBaseAPI`) extracting pre-bundled `assets/tessdata/eng.traineddata` to `filesDir/tessdata/` once; exposes `extractText(bitmap)` and `extractWordBoxes(bitmap)` for both Image OCR and Searchable PDF OCR.
- **Bundled Asset:** `app/src/main/assets/tessdata/eng.traineddata`

---

### Phase 3 — Image Tool Suite (4 Net-New Tools)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/image/BackgroundRemoverEngine.kt`**
  - **What:** Offline ONNX Runtime inference engine loading pre-bundled `assets/models/u2netp.onnx` (320×320 normalized tensor → alpha matte resized with bilinear smoothing → composited onto transparent PNG or chosen solid background color).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/image/BackgroundRemoverActivity.kt`** (+ `activity_background_remover.xml` & `activity_background_remover_tv.xml`)
  - **What:** Before/after preview, transparent PNG vs solid color picker, save to chosen folder.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/image/ImageOcrActivity.kt`** (+ `activity_image_ocr.xml` & `activity_image_ocr_tv.xml`)
  - **What:** Runs `OfflineOcrEngine.extractText`, displays editable/selectable extracted text with one-tap Copy and Save as `.txt`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/image/PhotoQrScannerActivity.kt`** (+ `activity_photo_qr_scanner.xml` & `activity_photo_qr_scanner_tv.xml`)
  - **What:** Decodes single or multiple QR/1D/2D barcodes from a photo using already-bundled ZXing (`MultiFormatReader` + `GenericMultipleBarcodeReader` + `HybridBinarizer` with fallback `GlobalHistogramBinarizer`), displaying decoded results with Copy / Open URL / Share actions.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/image/PhotoCollageActivity.kt`** (+ `activity_photo_collage.xml` & `activity_photo_collage_tv.xml`)
  - **What:** 2–9 photo collage builder with layout grid templates (`CollageLayoutTemplates.kt`), spacing, corner radius, aspect ratio (1:1, 4:5, 16:9, 3:4), background color, and high-res Canvas export.
- **Bundled Asset:** `app/src/main/assets/models/u2netp.onnx`

---

### Phase 4 — Video Tool Suite (7 Tools)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/video/VideoToolsActivity.kt`** (+ `activity_video_tools.xml` & `activity_video_tools_tv.xml`)
  - **What:** Unified Video Editor screen driven by `EXTRA_VIDEO_TOOL_MODE` (`TRIM`, `JOIN`, `CROP`, `ROTATE`, `REMOVE_AUDIO`, `SPEED`, `VIDEO_TO_GIF`) with Media3 `ExoPlayer` preview, range slider / crop overlay / rotation buttons / speed slider (0.25×–4×) / GIF FPS & width controls, and background execution via `ToolOperationWorker`.
- **Native Video Filtergraph Operations (`app/src/main/cpp/ffmpeg_jni.c`):**
  - `nativeTrimVideo` (lossless stream copy or accurate re-encode)
  - `nativeJoinVideos` (`concat` demuxer for matching streams, `concat` filtergraph fallback for mismatched codecs/resolutions)
  - `nativeCropVideo` (`crop` filter + MediaCodec H.264 encode)
  - `nativeRotateVideo` (`transpose` / `hflip` / `vflip` + metadata/re-encode)
  - `nativeRemoveAudio` (lossless video stream copy dropping audio streams)
  - `nativeChangeVideoSpeed` (`setpts` + optional `atempo` or mute)
  - `nativeVideoToGif` (2-pass `fps,scale,palettegen` + `paletteuse` → `ff_gif_encoder`)

---

### Phase 5 — Audio Tool Suite (5 Net-New Tools)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/audio/AudioToolsActivity.kt`** (+ `activity_audio_tools.xml` & `activity_audio_tools_tv.xml`)
  - **What:** Unified Audio Editor screen driven by `EXTRA_AUDIO_TOOL_MODE` (`CUT`, `JOIN`, `REMOVE_SILENCE`, `SPEED_PITCH`, `VOICE_CLEANER`) with timeline/waveform preview, ExoPlayer before/after preview, silence threshold (dB) & duration controls, independent speed/pitch sliders, noise reduction strength slider, and background execution via `ToolOperationWorker`.
- **Native RNNoise Voice Cleaner:**
  - `app/src/main/cpp/rnnoise/` (BSD-3-Clause C sources) + `app/src/main/cpp/rnnoise_jni.c` (48 kHz frame denoiser paired with FFmpeg `swresample` decode/encode).
- **Native Audio Filtergraph Operations (`app/src/main/cpp/ffmpeg_jni.c`):**
  - `nativeCutAudio`, `nativeJoinAudio` (`concat`), `nativeRemoveSilence` (`silenceremove`), `nativeSpeedPitchAudio` (`asetrate` + `aresample` + `atempo`), `nativeDenoiseAudio` (decode → 48 kHz float → RNNoise → re-encode).

---

## Files to Modify

### Main Menu Tile Registration (Phase 1)
1. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageItem.kt`** (L29–64, L103–113, L120–130)
   - Add `val isToolsTile: Boolean = false`; include `isToolsTile` in `isHideable` and `!isToolsTile` in `isActualStorage`.
2. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TileOrderManager.kt`** (L41–50)
   - Add `item.isToolsTile` to `isFeatureTile(item)`.
3. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`** (L623–669, L2846–2875, L3004–3019, L3151–3260, L5557–5636)
   - Add `"tools_tile"` in `buildAllKnownTiles()`, `loadStorageVolumes()` (gated by `showFeatureTiles`), `showColorPickerForTile()`, `filterForTileIconPicker()`, and launch `ToolsHubActivity` in `onStorageTileClicked()`.

### Icon, Toolbar & 4-Browser Synchronization (Phase 1)
4. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationManager.kt`** (L23–98) — add `R.drawable.ic_tools_hub` to `ALL_BUILTIN_ICONS`.
5. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationActivity.kt`** (L625–668) — add `toolbar_tools_hub` icon entry in `buildToolbarIcons()` (Main Menu tile auto-loads from `buildAllKnownTiles()`).
6. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconPackExportActivity.kt`** (L124–141) — add `toolbar_tools_hub` to toolbar export keys.
7. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsPreferenceManager.kt`** (L9–95) — add `KEY_TOOLS_HUB` and `ACTION_TOOLS_HUB`.
8. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsActivity.kt`** (L142–269) — register `KEY_TOOLS_HUB` / `ACTION_TOOLS_HUB` in `getSections()`, `getQuickActionDef()`, and `mapPrefKeyToQuickAction()`.
9. **`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/FloatingQuickActionBar.kt`** (L151–188, L305–345) — handle `ACTION_TOOLS_HUB` visibility and icon/label resolution.
10. **All 4 Browsers (Synchronized, Zero Activity Casts in Fragments, Twin Window Safe):**
    - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` (L2943+, L3802+)
    - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt` (L1573+, L2479+) — uses `requireContext()` / `startActivity(...)` directly, no Activity cast.
    - `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` (L2855+, L3077+)
    - `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt` (L1372+, L1638+) — self-contained with `requireContext()`.
    - In each browser: add "All Tools / Tools Hub" action in `buildSelectionToolActions` and `handleQuickActionClick` passing currently selected file paths (or opening Tools Hub directly) so users can jump straight from any selected file(s) into the Tools Hub.

### Settings Backup Registration (Phase 1)
11. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`** (L301–382, L741–805)
    - Register `"tools_hub_prefs"` in `getAvailableBackupItems()` and `parseBackupContent()` with `R.string.backup_pref_tools_hub`.

### Existing Tools Extended (Phase 1)
12. **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageCompressActivity.kt`** (L51–54, L129–170, L413–415) + `activity_image_compress.xml` & `activity_image_compress_tv.xml`
    - Add `EXTRA_INITIAL_MODE` (`"quality"`, `"exact_size"`, `"resize"`, `"convert"`), add **Target Exact Size** (KB/MB) UI toggle, and integrate `TargetSizeCalculator` binary-search compression + optional auto-downscale fallback.
13. **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ExifToolsActivity.kt`** (L58–60, L146, L236–261)
    - Add `EXTRA_INITIAL_TAB` and `EXTRA_CLEAN_PRESET` (`"gps_only"`, `"full"`, `"custom"`) so launching "Remove Location from Photos" opens directly to the Clean tab with GPS-only pre-selected.
14. **`app/src/main/java/za/kilowatch/ultimatefilemanager/util/PdfConverter.kt`** (L55–269) & **`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/ConvertToPdfDialog.kt`** (L94–156)
    - Add `convertImagesToPdf(...)`, `lockPdf(...)`, and `unlockPdf(...)` to `PdfConverter.kt`; extend `ConvertToPdfDialog.kt` to accept `image_paths: ArrayList<String>`.

### Native FFmpeg & Build / Manifest / Legal Files
15. **`app/src/main/cpp/CMakeLists.txt`** (L51–77)
    - Import and link `libavfilter.so` into `ffmpeg_jni`; add `lame` static library (Phase 1) and `rnnoise` static library (Phase 5) with `-Wl,-z,max-page-size=16384`.
16. **`app/src/main/cpp/ffmpeg_jni.c`** (L26–31 + new JNI entry points)
    - Call `av_jni_set_java_vm(vm, NULL)` in `JNI_OnLoad`; add progress/cancel callback support; add native audio/video filtergraph & transcode functions.
17. **`app/src/main/java/za/kilowatch/ultimatefilemanager/media/FFmpegMediaHelper.kt`** & **`MediaOperationWorker.kt`**
    - Expose progress/cancel callbacks and new `external fun` signatures cleanly.
18. **`app/src/main/AndroidManifest.xml`**
    - Declare `ToolsHubActivity`, `PdfLockUnlockActivity`, `AudioConvertActivity`, `PdfEditSignActivity`, `PdfMergeSplitActivity`, `PdfPageToolsActivity`, `BackgroundRemoverActivity`, `ImageOcrActivity`, `PhotoQrScannerActivity`, `PhotoCollageActivity`, `VideoToolsActivity`, `AudioToolsActivity` (all `android:exported="false"` with standard `configChanges`).
19. **`gradle/libs.versions.toml`**, **`app/build.gradle.kts`**, **`app/proguard-rules.pro`**
    - Add new dependencies (see Dependencies section), `licensee` allow-list checks, and surgical R8 keep rules only (audited against AAR consumer rules — zero blanket wildcards).
20. **Legal & Localization Files:**
    - `app/src/main/res/values/strings.xml` (all new UI strings + `backup_pref_tools_hub` + `icon_*` strings; run `python -u translate_strings.py verify` at the end of implementation).
    - `app/src/main/res/values/strings_policy.xml` (and delete any modified existing keys from `app/src/main/res/values-*/strings_policy.xml`), `WEBSITE/UFMTerms.html`, `WEBSITE/UFMPrivacyPolicy.html`, `URL/UFMTerms.html`, `PolicyViewBuilder.kt`, and `res/raw/licenses.json` (auto-updated on Gradle build).
    - Verified `app/src/foss/res/`, `app/src/tv/res/`, `app/src/google/res/` — no conflicting overrides for Tools Hub layouts/strings.

---

## Data Model

```kotlin
enum class ToolCategory { PDF, IMAGE, VIDEO, AUDIO, UTILITY }

enum class ToolInputMode { NONE, SINGLE_FILE, MULTI_FILE }

data class ToolDefinition(
    val id: String,
    val titleRes: Int,
    val subtitleRes: Int,
    val keywordsRes: Int,
    val iconRes: Int,
    val category: ToolCategory,
    val inputMode: ToolInputMode,
    val allowedExtensions: Set<String>,
    val tvSupported: Boolean = true,
    val phase: Int = 1
)
```
- **Pure-Kotlin Logic:** `ToolSearchEngine`, `TargetSizeCalculator`, `PdfPageRangeParser`, and `CollageLayoutTemplates` contain zero Android framework or `android.util.Log` imports so they run directly under `./gradlew testMobileGoogleDebugUnitTest`.
- **SharedPreferences (`tools_hub_prefs`):** Single JSON array key `recent_tool_ids` (max 6 strings), registered in `SettingsBackupManager.kt`.

---

## Dependencies

| Dependency | Version | License | Purpose | Flavour Support |
|---|---|---|---|---|
| `cz.adaptech.tesseract4android:tesseract4android` | `4.9.0` | Apache-2.0 | Offline OCR (Searchable PDF + Copy Text from Image) | Google, Amazon, FOSS |
| `com.microsoft.onnxruntime:onnxruntime-android` | `1.32.0` | MIT | Offline Background Removal (`u2netp.onnx`) | Google, Amazon, FOSS |
| `org.commonmark:commonmark` (+ `commonmark-ext-gfm-tables`) | `0.33.0` | BSD-2-Clause | Markdown → HTML → PDF | Google, Amazon, FOSS |
| `libmp3lame` (C source in `cpp/lame/`) | `3.100` | LGPL-2.0 | Offline MP3 encoding (`Video to MP3`, `Convert Audio`) | Google, Amazon, FOSS |
| `rnnoise` (C source in `cpp/rnnoise/`) | latest `master` | BSD-3-Clause | Offline neural Voice Cleaner / Background Noise Remover | Google, Amazon, FOSS |
| **Already Bundled** | | | | |
| `com.tom-roush:pdfbox-android` | `2.0.27.0` | Apache-2.0 | PDF Merge, Split, Lock/Unlock, Watermark, Crop, Sign, Extract | All |
| `com.google.zxing:core` | `3.5.4` | Apache-2.0 | Scan QR / Barcodes in Photos | All |
| `org.apache.poi:poi` + `poi-scratchpad` | `3.17` | Apache-2.0 | Legacy `.doc` reading for Word → PDF | All |
| Bundled FFmpeg `libavfilter.so` + `libavcodec.so` | `8.1.2` | LGPL-2.1 | Trim, Join, Crop, Rotate, Mute, Speed, Video→GIF, Audio Cut/Join/Silence/Speed-Pitch | All |

- **R8 & 16 KB Alignment Policy:**
  - Audit bundled AAR consumer ProGuard rules for `tesseract4android` and `onnxruntime-android` before adding any custom rules; keep only JNI native signatures if not already covered by consumer rules (zero blanket wildcards).
  - All CMake-built native `.so` libraries (`ffmpeg_jni`, `lame`, `rnnoise`) link with `-Wl,-z,max-page-size=16384`.
  - Verify `assembleMobileGoogleRelease`, `assembleMobileAmazonRelease`, `assembleMobileFossRelease`, and `assembleTvGoogleRelease` all build cleanly and maintain >80% R8 optimization/obfuscation/shrinking scores.

---

## Test Plan

### Automated Unit Tests (`./gradlew testMobileGoogleDebugUnitTest`)
- `ToolSearchEngineTest`: Query matching across titles, categories, and keyword aliases; combined category chip + text query; case-insensitivity; empty-state behavior.
- `TargetSizeCalculatorTest`: Binary-search quality convergence, unreachable target size detection, and downscale factor calculation.
- `PdfPageRangeParserTest`: Valid ranges (`1-3, 5, 7-10`), split-every-N, out-of-bounds clamping, duplicate/overlapping ranges, and invalid syntax rejection.
- `CollageLayoutTemplatesTest`: Normalized grid bounds for 2–9 photos ensuring no overlap and full canvas coverage.
- `ToolCatalogTest`: Verifies all 36 Issue #98 tools exist, have unique IDs, valid extensions, and no duplicates.

### Build & Flavour Verification
- `./gradlew assembleMobileGoogleDebug assembleTvGoogleDebug assembleMobileFossDebug assembleMobileAmazonDebug`
- `python -u translate_strings.py verify` after adding string resources.
- R8 release build verification (`assembleMobileGoogleRelease`) + `r8-analyzer` check + `llvm-readelf -l` 16 KB alignment verification on new native `.so` binaries.

### Manual & On-Device Verification (Mobile + Android TV)
- **Tools Hub:** Open from Main Menu tile & from all 4 browsers (Standalone, Tabbed, Twin Window); search by tool name and keywords ("ocr", "mp3", "gps", "qr", "gif"); test category chips and clear search.
- **Offline Airplane Mode Test:** Enable Airplane Mode and verify OCR (Image + Searchable PDF), Remove Background, Voice Cleaner, PDF, Image, Video, and Audio tools all succeed with zero network calls.
- **Edge Cases:** Encrypted PDF password prompt (correct & wrong password), video with no audio stream, photo with no QR/text, unreachable exact KB target, cancelling mid-operation (verify temp files deleted), SAF & SMB/network source/destination files.
- **Android TV D-Pad & Readability:** Verify yellow focus highlight with dark text on every focusable item (search bar, chips, tool tiles, dialog buttons), visible accent-bordered selected state on active category chips when unfocused, readable frosted-glass unfocused buttons with bright white text, and Colorblind Palette compliance.

---

## Risks & Mitigations
- **APK Size Increase from Bundled Models (`eng.traineddata` ~4 MB + `u2netp.onnx` ~4.7 MB + ONNX Runtime + Tesseract native libs):** User explicitly approved bundled offline models with no APK size concern; we still pick compact quantized/fast models (`u2netp.onnx` + `tessdata_fast` `eng.traineddata`) and ABI splits on Play Store to keep per-device download lean.
- **Large Video / High-Res PDF OOM:** Process PDFs page-by-page recycling each `Bitmap` immediately; stream video/audio through native FFmpeg C buffers rather than loading files into JVM heap.
- **FFmpeg MediaCodec Hardware Encoder Quirks Across Devices:** Initialize `av_jni_set_java_vm(vm, NULL)` in `JNI_OnLoad` and fall back gracefully to `mpeg4` / Android `MediaCodec` Kotlin pipeline if a device rejects a specific H.264 profile/resolution (e.g., odd crop dimensions — enforce even width/height `w & ~1`).
- **Scope Size (36 Tools):** Strictly execute in **5 sequential milestones** (Phase 1 → Phase 5), compiling and verifying each phase before advancing so the codebase remains green throughout.
- **FOSS / Amazon Store Compliance:** Zero GMS/Play Services or proprietary SDKs in any tool; every new dependency is Apache-2.0, MIT, BSD, or LGPL and passes the 7-location Legal/Licensee checklist.
