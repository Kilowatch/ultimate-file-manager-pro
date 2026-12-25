# Task List: Tools Hub with Search Bar & Media/Document Tool Suite (Issue #98)

## Setup
- [x] [T001] [P] Add open-source offline dependencies to `gradle/libs.versions.toml` and `app/build.gradle.kts` (`cz.adaptech.tesseract4android:tesseract4android:4.9.0`, `com.microsoft.onnxruntime:onnxruntime-android:1.32.0`, `org.commonmark:commonmark:0.33.0`, `org.commonmark:commonmark-ext-gfm-tables:0.33.0`) and verify `licensee` allow-list compatibility across Google, Amazon, and FOSS flavours
- [x] [T002] [P] Bundle pre-downloaded offline open-source assets in `app/src/main/assets/`: `tessdata/eng.traineddata` (English fast Tesseract model, ~4 MB) and `models/u2netp.onnx` (Apache-2.0 U²-Net-P background removal model, ~4.7 MB)
- [x] [T003] [P] Update `app/src/main/cpp/CMakeLists.txt` to import and link already-bundled `libavfilter.so` into `ffmpeg_jni`, and add 16 KB-aligned (`-Wl,-z,max-page-size=16384`) static C library targets for `libmp3lame` (`app/src/main/cpp/lame/`) and `rnnoise` (`app/src/main/cpp/rnnoise/`)
- [x] [T004] [P] Update `app/src/main/cpp/ffmpeg_jni.c` (`JNI_OnLoad`) to call `av_jni_set_java_vm(vm, NULL)` for MediaCodec hardware encoding and add a reusable JNI progress-percentage + `AtomicBoolean` cancellation bridge checked inside native processing loops
- [x] [T005] Create `app/src/main/res/drawable/ic_tools_hub.xml` (plus any category/tool vector drawables) and add all new English string resources to `app/src/main/res/values/strings.xml` (Hub labels, search hints, all 36 tool titles/subtitles/keywords, `backup_pref_tools_hub`, and `icon_*` keys)

## Foundation
- [x] [T006] [P] Create pure-Kotlin models and logic (zero `android.util.Log` imports for plain-JUnit compatibility): `tools/model/ToolModels.kt`, `tools/model/ToolCatalog.kt` (all 36 Issue #98 tools + existing utilities, zero duplicates), `tools/model/ToolSearchEngine.kt`, `tools/model/TargetSizeCalculator.kt`, `tools/model/PdfPageRangeParser.kt`, and `tools/model/CollageLayoutTemplates.kt`
- [x] [T007] [P] Create `tools/common/ToolFileStagingHelper.kt` for unified Local, SAF, and Network/Cloud input staging, free-space validation (`StatFs`), collision-safe output naming, write-back to Local/SAF/Network destinations, `MediaScannerNotifier` registration, and temp cleanup
- [x] [T008] [P] Create `tools/common/ToolOperationWorker.kt` (foreground `CoroutineWorker` with determinate `setProgress`, notification progress updates, cooperative cancellation, and automatic partial-output cleanup) and wire progress/cancellation into `media/FFmpegMediaHelper.kt` & `media/MediaOperationWorker.kt`
- [x] [T009] Create `tools/common/ToolPreferencesManager.kt` (`tools_hub_prefs` for Recent Tools max 6) and register `"tools_hub_prefs"` in `settings/SettingsBackupManager.kt` (`getAvailableBackupItems()` & `parseBackupContent()`)
- [x] [T010] Create `tools/ocr/OfflineOcrEngine.kt` wrapping `Tesseract4Android` (`TessBaseAPI`) with one-time extraction of `assets/tessdata/eng.traineddata` to `filesDir/tessdata/`, exposing `extractText(bitmap)` and `extractWordBoxes(bitmap)`

## Feature Implementation

### Milestone 1 — Tools Hub, Search Bar, Entry Points & Existing/Extended Tools
- [x] [T011] [P] Register the Main Menu **Tools** tile across `storage/StorageItem.kt` (`isToolsTile`, `isHideable`, `!isActualStorage`), `storage/TileOrderManager.kt` (`isFeatureTile`), and `storage/StorageBrowserActivity.kt` (`buildAllKnownTiles()`, `loadStorageVolumes()`, `showColorPickerForTile()`, `filterForTileIconPicker()`, `onStorageTileClicked()`)
- [x] [T012] [P] Complete the Icon & Toolbar registration checklist for `ic_tools_hub` / `KEY_TOOLS_HUB` / `ACTION_TOOLS_HUB` across `IconCustomizationManager.kt`, `IconCustomizationActivity.kt`, `IconPackExportActivity.kt`, `ToolbarIconsPreferenceManager.kt`, `ToolbarIconsActivity.kt`, and `FloatingQuickActionBar.kt`
- [x] [T013] [P] Synchronize the "Tools Hub" entry point across all 4 browser implementations (`FileBrowserActivity.kt`, `FileBrowserFragment.kt`, `NetworkBrowserActivity.kt`, `NetworkBrowserFragment.kt`) — zero Activity casts in Fragments, Twin Window safe, passing selected file paths when active
- [x] [T014] [P] Create `tools/hub/ToolsHubActivity.kt`, `tools/hub/ToolsHubAdapter.kt`, and dual layouts (`activity_tools_hub.xml`, `activity_tools_hub_tv.xml`, `item_tool_card.xml`, `item_tool_card_tv.xml`, `item_tool_section_header.xml`, `item_tool_section_header_tv.xml`) with pinned search bar, category filter chips (`All`, `PDF`, `Image`, `Video`, `Audio`, `Utilities`), collapsible "Recently Used" row, empty search state, `attachBaseContext`, `EdgeToEdge`, `UFMStandard`, and TV 3-state focus/selected/unfocused + `ColorblindPalette` compliance
- [x] [T015] Extend `viewer/ImageCompressActivity.kt` (+ `activity_image_compress.xml`, `activity_image_compress_tv.xml`) with `EXTRA_INITIAL_MODE` (`quality`, `exact_size`, `resize`, `convert`), Target Exact Size (KB/MB) mode using `TargetSizeCalculator` (with unreachable-target auto-downscale prompt), and empty-launch "Add Files" UFM picker support
- [x] [T016] Extend `viewer/ExifToolsActivity.kt` with `EXTRA_INITIAL_TAB`, `EXTRA_CLEAN_PRESET` (`gps_only` for "Remove Location from Photos"), and empty-launch "Add Files" UFM picker support; also add empty-launch "Add Files" support to `viewer/GifCreatorActivity.kt`
- [x] [T017] Extend `util/PdfConverter.kt` with `convertImagesToPdf(...)`, `lockPdf(...)`, and `unlockPdf(...)`; extend `ui/ConvertToPdfDialog.kt` to accept multi-image `image_paths`; create `tools/pdf/PdfLockUnlockActivity.kt` (+ `activity_pdf_lock_unlock.xml` & `activity_pdf_lock_unlock_tv.xml`)
- [x] [T018] Implement native `app/src/main/cpp/lame_jni.c` + FFmpeg audio decode/encode pipeline for MP3, AAC/M4A, WAV, FLAC, and OGG/Opus; create `tools/audio/AudioConvertActivity.kt` (+ `activity_audio_convert.xml` & `activity_audio_convert_tv.xml`) covering **Video to MP3** and **Convert Audio**

### Milestone 2 — PDF Tool Suite (12 Net-New Tools)
- [x] [T019] [P] Create `tools/pdf/PdfToolboxEngine.kt` implementing Merge PDFs, Split PDF, PDF to Images, Watermark PDF (text/image, opacity, angle, placement), Crop PDF Margins, Detect & Remove Blank Pages, and Extract Images from PDF with encrypted-PDF password handling and page-by-page bitmap recycling
- [x] [T020] Extend `tools/pdf/PdfToolboxEngine.kt` with PDF to Word (`.docx` direct OOXML ZIP/XML), Word to PDF (`.docx` ZIP/XML + `.doc` Apache POI → styled offline PDF), Markdown to PDF (`commonmark` → styled offline PDF), and Make PDF Searchable with OCR (`OfflineOcrEngine` invisible text layer via PDFBox)
- [x] [T021] Create `tools/pdf/SignaturePadView.kt` and `tools/pdf/PdfEditSignActivity.kt` (+ `activity_pdf_edit_sign.xml` & `activity_pdf_edit_sign_tv.xml`) for **Edit, Fill & Sign PDF** (AcroForm fields, text/date annotations, freehand/saved signatures, D-pad placement support on TV, flatten & save)
- [x] [T022] Create `tools/pdf/PdfMergeSplitActivity.kt` (+ `activity_pdf_merge_split.xml` & `activity_pdf_merge_split_tv.xml`) for **Merge PDFs** (reorderable list) and **Split PDF** (custom ranges, every N pages, extract all)
- [x] [T023] Create `tools/pdf/PdfPageToolsActivity.kt` (+ `activity_pdf_page_tools.xml` & `activity_pdf_page_tools_tv.xml`) covering Watermark, Crop Margins, Remove Blank Pages (with sensitivity slider & preview), PDF to Images, Extract Images, Searchable OCR PDF, PDF to Word, Word to PDF, and Markdown to PDF

### Milestone 3 — Image Tool Suite (4 Net-New Tools)
- [x] [T024] [P] Create `tools/image/BackgroundRemoverEngine.kt` (ONNX Runtime + pre-bundled `u2netp.onnx` alpha matte) and `tools/image/BackgroundRemoverActivity.kt` (+ `activity_background_remover.xml` & `activity_background_remover_tv.xml`) with before/after preview and transparent PNG / solid background export
- [x] [T025] Create `tools/image/ImageOcrActivity.kt` (+ `activity_image_ocr.xml` & `activity_image_ocr_tv.xml`) for **Copy Text from Image** using `OfflineOcrEngine` with editable text box, one-tap Copy, and Save as `.txt`
- [x] [T026] Create `tools/image/PhotoQrScannerActivity.kt` (+ `activity_photo_qr_scanner.xml` & `activity_photo_qr_scanner_tv.xml`) for **Scan QR Codes in Photos** using already-bundled ZXing `MultiFormatReader` / `GenericMultipleBarcodeReader` with Copy / Open URL / Share actions
- [x] [T027] Create `tools/image/PhotoCollageActivity.kt` (+ `activity_photo_collage.xml` & `activity_photo_collage_tv.xml`) for **Photo Collage** (2–9 photos, layout templates, spacing, corner radius, aspect ratio, background color, high-res Canvas export)

### Milestone 4 — Video Tool Suite (7 Tools)
- [x] [T028] [P] Implement native FFmpeg `libavfilter` + MediaCodec video operations in `app/src/main/cpp/ffmpeg_jni.c` and `media/FFmpegMediaHelper.kt`: `nativeTrimVideo`, `nativeJoinVideos`, `nativeCropVideo` (even-dimension enforcement), `nativeRotateVideo`, `nativeRemoveAudio`, `nativeChangeVideoSpeed`, and 2-pass palette `nativeVideoToGif` (all supporting progress & cooperative cancellation)
- [x] [T029] Create `tools/video/VideoToolsActivity.kt` (+ `activity_video_tools.xml` & `activity_video_tools_tv.xml`) with Media3 `ExoPlayer` preview and mode-specific UFMStandard controls for **Trim**, **Join**, **Crop**, **Rotate**, **Remove Sound**, **Change Speed**, and **Video to GIF**

### Milestone 5 — Audio Tool Suite (5 Net-New Tools)
- [x] [T030] [P] Implement `app/src/main/cpp/rnnoise_jni.c` and native FFmpeg `libavfilter` audio operations in `app/src/main/cpp/ffmpeg_jni.c` / `media/FFmpegMediaHelper.kt`: `nativeCutAudio`, `nativeJoinAudio`, `nativeRemoveSilence` (`silenceremove`), `nativeSpeedPitchAudio` (`asetrate`/`aresample`/`atempo`), and `nativeDenoiseAudio` (48 kHz RNNoise pipeline)
- [x] [T031] Create `tools/audio/AudioToolsActivity.kt` (+ `activity_audio_tools.xml` & `activity_audio_tools_tv.xml`) with playback preview and mode-specific UFMStandard controls for **Cut Audio**, **Join Audio**, **Remove Silence**, **Speed & Pitch**, and **Voice Cleaner & Background Noise Remover**
- [x] [T032] Declare all new Activities in `app/src/main/AndroidManifest.xml` (`android:exported="false"`, standard `configChanges`) and wire all 36 tools + existing utilities in `ToolsHubActivity.kt`

## Code Review
- [x] [T033] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval)

## Polish & Testing
- [x] [T034] Write plain-JUnit unit tests (`ToolSearchEngineTest`, `TargetSizeCalculatorTest`, `PdfPageRangeParserTest`, `CollageLayoutTemplatesTest`, `ToolCatalogTest`), verify tests can fail on broken logic, and run `./gradlew testMobileGoogleDebugUnitTest`
- [x] [T035] Complete the 7-location New Dependency Legal & R8 Checklist: update `app/src/main/res/values/strings_policy.xml` (deleting any modified existing keys from all `app/src/main/res/values-*/strings_policy.xml`), `WEBSITE/UFMTerms.html`, `WEBSITE/UFMPrivacyPolicy.html`, `URL/UFMTerms.html`, `PolicyViewBuilder.kt`, audit AAR R8 consumer rules & add surgical `app/proguard-rules.pro` rules only (no blanket wildcards), and verify `res/raw/licenses.json`
- [x] [T036] Sweep all flavour resource overrides (`app/src/foss/res/`, `app/src/tv/res/`, `app/src/google/res/`) to ensure no stale or conflicting overrides affect Tools Hub or modified layouts/strings
- [x] [T037] Build and verify variants one by one (never combined): `./gradlew assembleMobileGoogleDebug`, then `./gradlew assembleTvGoogleDebug`, then `./gradlew assembleMobileFossDebug`, then `./gradlew assembleMobileAmazonDebug`, then `./gradlew assembleMobileGoogleRelease` (verifying R8 scores >80% and 16 KB ELF alignment on new native `.so` libraries)
- [x] [T038] Update `CHANGELOG.md` under the current top version header (`### Added` / `### Changed`, no version bump)
- [x] [T039] Run `python -u translate_strings.py verify` to sync translations
- [x] [T040] Stage all feature changes (excluding unrelated dirty submodules) and make a git commit
- [x] [T041] Run `/reddit` (producing `.plans/reddit-post.md`) — pre-approved; do not pause for approval
