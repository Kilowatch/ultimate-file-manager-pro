# Implementation Plan: Tools Suite Full Audit, Defect Remediation & Per-Tool Verification

## Goals
Remediate every defect identified in `.plans/spec.md` across all **40 Tools Hub features** (14 PDF, 8 Image, 7 Video, 7 Audio, 4 Utilities) plus shared infrastructure, release R8/ProGuard safety, zero-telemetry compliance, and Android TV D-pad UX, and verify **every single tool individually** with real output-content assertions:
- **Zero telemetry & clean release builds:** Remove merged `ai.onnxruntime.TelemetryInitializer`; add surgical R8 keep rules for ONNX Runtime & Tesseract; replace blanket PDFBox wildcard to maintain >80% R8 scores.
- **Shared infrastructure hardened:** Collision-safe Local/SAF/Network output publishing, `cacheDir/unified_picker` cleanup, "Open File" + non-trapping "Open Folder" + Network folder open in completion dialog, `adjustResize` + `WindowInsetsCompat.Type.ime()` on all tool activities, and consistent browser entry points.
- **All 40 tools confirmed working individually:** Including user-reported **Change Video Speed** (`vid_speed`) and **Watermark PDF** (`pdf_watermark`), critical data-loss fix in **Remove Location** (`img_remove_location`), and all remaining PDF, Image, Video, Audio, and Utility defects.
- **1-to-1 per-tool task & verification structure:** Organized into independent modules/tracks so `/tasks` generates one task per tool and `/implement` can parallelize safely across independent subsystems (PDF, Image, Video/Audio Native C++, Utilities/Infra).

---

## Architecture Overview

### 1. Shared Foundation Layer (Unblocks All Categories)
- **Unified EXIF-Aware Image Decoder (`ToolImageDecoder.kt`):** Single OOM-safe, bounded-memory bitmap decoder shared by `ImageCompressActivity`, `BackgroundRemoverActivity`, `ImageOcrActivity`, `PhotoQrScannerActivity`, `PhotoCollageActivity`, `PdfConverter`, and `GifCreatorActivity`. Supports RAW (`DngDecodeHelper`), JXL (`JxlCoder`), HEIC/HEIF/AVIF (`HeifCoder` / `ImageDecoder`), and standard formats (`BitmapFactory`), applying full `androidx.exifinterface.media.ExifInterface` orientation (90°/180°/270° + horizontal/vertical flips) and optional white-background alpha matting for opaque outputs (JPEG/PDF/QR).
- **Shared Encrypted-PDF Password Flow (`PdfPasswordPromptHelper.kt`):** UFMStandard glass password dialog (`bg_dialog_glass`, `R.style.UFM_Dialog`, embedded buttons) reused across `PdfPageToolsActivity`, `PdfMergeSplitActivity`, and `PdfEditSignActivity`. Detects `InvalidPasswordException` / encrypted PDFs before work, prompts for password, retries on wrong password, and passes the verified password into `PdfToolboxEngine`.
- **Shared Staging, Publishing & Completion (`ToolFileStagingHelper.kt`, `ToolPickerHelper.kt`):**
  - Network/Cloud publishing checks remote directory listings to auto-suffix colliding filenames and uses `uploadStream(...)` where supported instead of double-buffering via `openOutputStream(...)`.
  - Tracks and cleans up `cacheDir/unified_picker/` downloads, deletes partial outputs on error/cancellation, registers new Local/SAF files with `UfmApplication.indexingRepository.notifyFileCreatedOrModified(...)`, checks `canWrite()` in `defaultOutputDirectory()`, and handles cross-mount renames via copy+delete fallback.
  - Completion dialog adds **"Open File"** (single output via `FileViewerRouter`), resolves volume root via `IndexingRepository.resolveStorageForPath(...)` + `EXTRA_FOCUS_PATH` for non-trapping **"Open Folder"**, and launches `NetworkBrowserActivity` for remote destinations.

### 2. Native FFmpeg / LAME / RNNoise Pipeline Overhaul (`app/src/main/cpp/ffmpeg_jni.c`)
All 7 Video tools and 7 Audio tools execute through `FFmpegMediaHelper.kt` -> `ffmpeg_jni.c` (bundled LGPL FFmpeg 8.1.2 + libmp3lame 3.100 + Mozilla RNNoise). Key architectural fixes:
- **Unified Packet/Frame Accounting:** Every native function tracks `written_packets` / `written_samples` and returns failure (`JNI_FALSE`) if 0 frames/packets were written — eliminating false-success empty `.mp4`/`.gif`/`.m4a`/`.mp3` files.
- **Universal EOF Flushing:** Drain `dec_ctx` (`avcodec_send_packet(dec_ctx, NULL)`), `SwrContext` (`swr_convert(..., NULL, 0)`), `libavfilter` (`av_buffersrc_add_frame_flags(src_ctx, NULL, 0)`), RNNoise synthesis tail, and remaining `< frame_size` samples in `AVAudioFifo` before flushing `enc_ctx`.
- **`nativeTransformVideo` Redesign (fixes `vid_speed`, `vid_crop`, `vid_rotate`):**
  1. Read `AV_PKT_DATA_DISPLAYMATRIX` from `in_v->codecpar->coded_side_data` via `av_display_rotation_get` and prepend auto-rotation (`transpose` / `hflip,vflip`) before user filters so portrait smartphone videos are always upright.
  2. Delay `buffer` filter init until frame 0 is decoded (preventing `AV_PIX_FMT_NONE` failure); propagate `sample_aspect_ratio`.
  3. **Eliminate hardcoded 30 fps `yuv_f->pts = frame_pts++`:** Rescale real `filt_f->pts` from `av_buffersink_get_time_base(sink_ctx)` to `enc_ctx->time_base` (and chain `fps=<target_fps>` when speed changes) so `setpts` speed multipliers genuinely scale playback speed & duration.
  4. **Audio speed & codec handling:** Add `audio_filter` parameter (e.g., chained `atempo` for `vid_speed` when unmuted) or AAC transcode fallback when input audio codec is not MP4-compatible.
  5. Properly drain `avcodec_receive_packet` on `AVERROR(EAGAIN)` for `h264_mediacodec` and use `write_header_faststart()`.
- **`nativeVideoToGif` Redesign (`vid_to_gif`):** Break out of read loop immediately on `sec > end_sec`; replace fixed `AV_PIX_FMT_RGB8` with `libavfilter` `split[s0][s1];[s0]palettegen[p];[s1][p]paletteuse` + `fps=<fps>,scale=<w>:-1:flags=lanczos` + input `DISPLAYMATRIX` auto-rotation (fixing colors, FPS drift, portrait orientation, and delayed `pix_fmt`).
- **`nativeTrimMedia` & `nativeJoinVideos` Redesign (`vid_trim`, `vid_remove_audio`, `aud_cut`, `vid_join`):** Exclude `AV_DISPOSITION_ATTACHED_PIC`; respect `in_ctx->start_time`; require IDR keyframe for video trim start; unify `common_base_ts` across streams; remove `start_sec - 0.5` hack for audio-only trim; in `nativeJoinVideos`, validate clip compatibility and transcode/normalize mismatched clips (including silent-track padding) instead of corrupting via blind stream copy.
- **Audio DSP Fixes (`aud_video_to_mp3`, `aud_convert`, `aud_join`, `aud_remove_silence`, `aud_speed_pitch`, `aud_voice_cleaner`):**
  - Finalize or disable LAME VBR/Xing placeholder tag (`lame_set_bWriteVbrTag(gfp, 0)` or write finalized tag at offset 0).
  - Resample AAC to valid MPEG-4 sample rates; fix Opus `AV_SAMPLE_FMT_FLTP`.
  - Prepend `aresample=44100` before `asetrate` and chain dual `atempo` filters for full `0.25×–4.0×` compensation in `aud_speed_pitch`.
  - Add `start_periods=1` + EOF filtergraph drain in `aud_remove_silence`.
  - Add 480-sample dry delay ring buffer aligned to RNNoise's 10 ms overlap-add latency + output clamping `[-1.0f, 1.0f]` in `aud_voice_cleaner`.

### 3. PDF Engine Overhaul (`PdfToolboxEngine.kt` + PDF Activities)
- **Watermark (`pdf_watermark`):** Use `page.cropBox ?: page.mediaBox` (with `lowerLeftX`/`lowerLeftY`) and `page.rotation`, dynamically scale font size to page dimensions, compute true centered rotated `Matrix`, use clearly visible default contrast + configurable opacity/color/style (centered diagonal, tiled, corners), and verify rendered watermark pixels in tests.
- **Unicode & Line Wrapping (`word_to_pdf`, `markdown_to_pdf`, `pdf_watermark`, `pdf_edit_sign`, `pdf_ocr_searchable`):** Map common Unicode punctuation (`“”‘’—–•…`) to WinAnsi-safe equivalents (or bundle/load Unicode TTF via `PDType0Font` when non-Latin characters appear) and wrap lines via real `font.getStringWidth(...)` measurement.
- **Document Structure Fidelity:** Strip illegal XML 1.0 control chars in `pdf_to_word`; parse `<w:br/>`, `<w:tab/>`, tables, headings, bold in `word_to_pdf`; visit GFM `TableBlock`/`TableRow`/`TableCell`, `HardLineBreak`, `ThematicBreak`, inline formatting, and fix `•` bullet in `markdown_to_pdf`; recurse `PDFormXObject` + deduplicate in `pdf_extract_images`; proportional scaling & rotation-aware OCR coordinate transforms in `pdf_to_images` / `pdf_ocr_searchable`.

### 4. Image & Privacy Fixes (`ExifPrivacyManager`, `ImageCompressActivity`, `BackgroundRemover`, `ImageOcr`, `PhotoQrScanner`, `PhotoCollage`)
- Replace overloaded `outputDir == null` in `ExifPrivacyManager` with explicit `ExifCleanDestinationMode` enum (eliminating the `"Save cleaned copies"` in-place overwrite data-loss bug), publish SAF/Network picks via `ToolFileStagingHelper`, and strip all GPS tags + XMP GPS/location nodes.
- Fix `ImageCompressActivity` Online Storage resolution (`OnlineStorageRepository`), SMB Server Mode prefix stripping, PNG Exact Size byte/extension mismatch, Resize `0×0` crash & single-dimension proportional scaling, and `formatSize()` `"$bytes B"` bug.
- Fix `BackgroundRemoverActivity` stale `resultBitmap` bug, alpha-mask caching for instant background switching, and degenerate matte normalization; fix `OfflineOcrEngine` atomic `eng.traineddata` extraction and sealed result errors; fix `PhotoQrScannerActivity` white-matte alpha compositing, `ALSO_INVERTED`, and 90°-rotated barcode fallback; fix `PhotoCollageActivity` uniform gutter math, templates for 5/7/9 photos, and photo list management.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolImageDecoder.kt` — Unified EXIF-Aware Image Decoder
- **What:** OOM-safe bounded decoder supporting RAW (`DngDecodeHelper`), JXL (`JxlCoder`), HEIC/HEIF/AVIF (`HeifCoder`/`ImageDecoder`), and standard `BitmapFactory` formats, with `androidx.exifinterface.media.ExifInterface` orientation (rotation + mirror flips) and optional white-background alpha matting.
- **Key details:** Pure helper API `decodeBounded(context, fileOrPath, maxDim, matteWhiteForOpaque = false): Bitmap?` + `decodeDimensions(context, fileOrPath): Pair<Int, Int>?`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfPasswordPromptHelper.kt` — Shared Encrypted PDF Password Dialog
- **What:** UFMStandard glass dialog (`bg_dialog_glass`, `R.style.UFM_Dialog`, embedded buttons, Mobile & TV compliant) prompting for a PDF password when `InvalidPasswordException` or encryption is detected.
- **Key details:** `suspend fun promptPasswordIfNeeded(activity: AppCompatActivity, file: File): String?` (returns `""` if unencrypted, verified password string if unlocked, or `null` if user cancelled).

### `app/src/main/res/layout/activity_exif_tools_tv.xml` — Android TV Layout for Remove Location / EXIF Tools
- **What:** Dedicated TV layout pair for `ExifToolsActivity` following UFMStandard (72dp TV header, `selector_tv_button` 3-state focus/selected/unfocused controls, D-pad navigable destination & preset cards, fading vertical scrollbar).
- **Key details:** Matches view IDs used by `ExifToolsActivity` (switching via `isTv = DeviceUtils.isTvDevice(this)` in existing `ExifToolsActivity` — one Activity class, two layouts).

### `app/src/main/res/layout/dialog_pdf_password.xml` & `app/src/main/res/layout/dialog_pdf_password_tv.xml` — Glass Password Prompt Layouts
- **What:** UFMStandard glass dialog layouts (Mobile & TV) with `TextInputLayout` (OutlinedBox, password toggle), embedded Primary/Cancel `MaterialButton`s.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/tools/` — Pure-JUnit Verification Suites
- `ToolsAudioVideoFilterTests.kt` — Tests `aud_speed_pitch` filter string generation (48 kHz/16 kHz/44.1 kHz, chained `atempo` across `0.25×–4.0×`), `aud_remove_silence` filter params, `vid_speed` `setpts` + `atempo` mapping, and timestamp validation.
- `ToolsPdfEngineLogicTests.kt` — Tests `PdfPageRangeParser`, XML 1.0 control-char stripping in `pdf_to_word`, Unicode/WinAnsi normalization, watermark coordinate/scaling math, and crop margin validation.
- `ToolsImageExifLogicTests.kt` — Tests `TargetSizeCalculator` (including unreachable targets & already-smaller inputs), `CollageLayoutTemplates` (2–9 photos, ≥2 templates each), uniform gutter math, resize validation (`0×0`, single-dimension), and `ExifCleanDestinationMode` non-destructive routing.

### `app/src/androidTest/java/za/kilowatch/ultimatefilemanager/tools/ToolsSuiteVerificationTest.kt` — On-Device End-to-End Functional Verification Suite
- **What:** Instrumented tests generating synthetic test PDFs (standard, rotated 90°, large 2000pt, encrypted, blank-page, embedded Form XObject image), test images (EXIF-rotated portrait, transparent PNG, inverted QR, transparent QR, high-res), test videos (30fps/60fps/portrait rotated with audio), and test audio (48 kHz tone, 44.1 kHz with silence, MP3 with cover art, noisy speech), executing each tool engine and asserting **real output content** (duration ratio for `vid_speed`, rendered pixel diff for `pdf_watermark`, stripped GPS+XMP & intact original for `img_remove_location`, non-truncated audio & aligned RNNoise output, valid `.docx` XML, etc.).

---

## Files to Modify

### A. Build, Manifest & R8
- **`app/src/main/AndroidManifest.xml` (L1399–1445, L725–727, providers):**
  - Remove `ai.onnxruntime.TelemetryInitializer` via `tools:node="remove"`.
  - Add `android:windowSoftInputMode="adjustResize"` to all 11 new tool activities.
  - Add `android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden"` to `VaultActivity`.
- **`app/proguard-rules.pro` (L303, L337–339, new surgical rules):**
  - Add surgical keep rules for the 13 JNI-referenced `ai.onnxruntime.*` classes and `TessBaseAPI.onProgressValues` / native methods.
  - Replace blanket `-keep class com.tom_roush.pdfbox.** { *; }` with surgical rules relying on `pdfbox-android` consumer ProGuard rules.
- **`app/src/main/cpp/lame/config.h` (L26, L30):**
  - Guard `SIZEOF_LONG` / `SIZEOF_UNSIGNED_LONG` with `#ifdef __LP64__ 8 #else 4` for 32-bit ARM correctness.

### B. Shared Tools Infrastructure & Tools Hub
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolFileStagingHelper.kt`:**
  - Network upload collision check (`uniqueFileName`) + `uploadStream(...)` where supported; `UfmApplication.indexingRepository.notifyFileCreatedOrModified(...)`; `canWrite()` check in `defaultOutputDirectory()`; full filename sanitization (control chars, trailing dots/spaces, 255-byte UTF-8 cap); copy+delete fallback in `applyCustomPrefixToOutputs`; delete partial files on error/cancel; `unified_picker` temp tracking/cleanup; localized error strings.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolOutputDestination.kt`:**
  - Harden `buildCustomFileName` / sanitization for control chars, trailing dots/spaces, and 255-byte UTF-8 length.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolPickerHelper.kt` + `dialog_tool_complete.xml` + `dialog_tool_complete_tv.xml` + `include_tool_save_location_tv.xml`:**
  - Add "Open File" button (single output), fix Local "Open Folder" using `IndexingRepository.resolveStorageForPath` + `EXTRA_FOCUS_PATH`, add Network "Open Folder" launching `NetworkBrowserActivity`, set explicit 650dp TV dialog width, localize `"+N more"`, and add TV focus stroke on `tilOutputName`/`edtOutputName`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolOperationWorker.kt`:**
  - Fix static map leak, wrap `setForeground` in `try/catch`, clamp notification ID positive, guard SAF/remote media scan, or remove dead unused code cleanly if unused.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/hub/ToolsHubActivity.kt` & `ToolCatalog.kt`:**
  - Preserve search relevance ranking when query is non-blank; clarify active category filter in empty state; set TV initial focus on `btnTvCatAll` and prevent `onResume()` focus jump; hide `util_scanner` on TV (or show proper TV-unsupported message); fix `UTIL_ANALYZER` icon (`ic_analyzer`).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` & `NetworkBrowserFragment.kt` & `FileBrowserActivity.kt` & `FileBrowserFragment.kt` & `LastLocationManager.kt`:**
  - Forward `EXTRA_PRESELECTED_PATHS` from Network browsers to `ToolsHubActivity`; exit selection mode in all 4 browsers on Tools Hub launch.
  - Sanitize & unique-name `unified_picker` downloads (`NetworkBrowserActivity.kt:8128-8187`); hide "Save Here" at empty `ShareType.TV` root (`L2147-2197`); add `isToolDestPicker` to `isAnyPicker` (`L865-870`); fix `"extra_picker_mode"` casing & `EXTRA_TOOL_DEST_PICKER` in `LastLocationManager.kt:209-275`.

### C. PDF Tools (All 14 Tools)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfToolboxEngine.kt`:**
  - Fix `watermarkPdf` (CropBox + origin + rotation, page-scaled font, true centered rotated Matrix, configurable opacity/color/position/tiling, normal blend/alpha state).
  - Fix `pdfToDocx` (strip illegal XML 1.0 control chars, standard OOXML parts, empty-text detection).
  - Fix `wordToPdf` (`<w:br/>`, `<w:tab/>`, table cells, headings/bold, magic-byte `.doc`/`.docx` detection, Unicode/punctuation normalization, real font-width wrapping).
  - Fix `markdownToPdf` (visit GFM `TableBlock`/`TableRow`/`TableCell`, `HardLineBreak`, `ThematicBreak`, inline styles/links, real visible bullets, real font-width wrapping).
  - Fix `extractImagesFromPdf` (recursive `PDFormXObject` scan + `COSBase` deduplication + preserve JPEG stream when lossless PNG unnecessary).
  - Fix `pdfToImages` & `makeSearchablePdf` (proportional clamping, rotation/CropBox/origin OCR text Matrix, distinct OCR error vs. 0-word result).
  - Fix `mergePdfs` (`MemoryUsageSetting.setupTempFileOnly()`), `splitPdf` (clean page cloning), `cropPdfMargins` (validation + per-edge/uniform + rotation-aware boxes), `detectBlankPages`/`removePages` (all-blank guard + sensitivity).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfPageToolsActivity.kt` + `activity_pdf_page_tools*.xml`:**
  - Wire `PdfPasswordPromptHelper`, watermark options (opacity, position/tiling, color), crop validation/per-edge inputs, PDF-to-Images format/scale, blank-page sensitivity + cancel check before `removePages`, single-file preselection clamp + singular button label, IME insets, partial output cleanup, and TV focus transfer to Cancel.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfEditSignActivity.kt` + `SignaturePadView.kt` + `activity_pdf_edit_sign*.xml`:**
  - Crop empty whitespace in `SignaturePadView.exportBitmap()`; cancel stale `renderCurrentPage()` via `previewJob`; wire `PdfPasswordPromptHelper`; detect & fill AcroForm fields; configurable placement/date/CropBox+rotation coordinates; TV touch-required banner; IME insets.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfMergeSplitActivity.kt` + `activity_pdf_merge_split*.xml`:**
  - Display total page count in Split mode; validate/default empty ranges; add `btnCancelOp`; add remove/reorder UI in Merge mode; wire `PdfPasswordPromptHelper`; clamp Split preselection to 1 file; IME insets.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfLockUnlockActivity.kt` + `util/PdfConverter.kt`:**
  - Return structured `PdfLockResult` distinguishing already-encrypted, not-encrypted, wrong-password, and IO error; upgrade `PdfConverter.convertImagesToPdf` to use `ToolImageDecoder` (white-matte alpha, JXL/HEIC/AVIF/EXIF) and standard page sizing with optional password/reorder UI; IME insets.

### D. Image Tools (All 8 Tools)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageCompressActivity.kt` + `activity_image_compress*.xml`:**
  - Integrate `ToolImageDecoder` (JXL/AVIF/HEIC/RAW/EXIF, OOM-safe cap + `OutOfMemoryError` handling) & white-matte alpha before JPEG.
  - Fix Online Storage upload (`OnlineStorageRepository` + `ToolFileStagingHelper`) and SMB Server Mode prefix stripping; remove duplicate `ShareType.WEBDAV` branch.
  - Fix PNG Exact Size extension/bytes mismatch, decimal target input, KB/MB label, unreachable/already-smaller feedback, resize validation (no `0×0` crash, single-dim auto-aspect, exact-dim toggle, source dims display), `_resized`/`_converted` collision-safe naming, `"$bytes B"` bug, duplicate `dialog.show()`, mode titles, and TV focus styling.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/image/BackgroundRemoverActivity.kt` & `BackgroundRemoverEngine.kt`:**
  - Extract `u2netp.onnx` once to `filesDir`; use `ToolImageDecoder`; clear stale `resultBitmap` & hide `btnSave` on new pick; cache alpha mask for instant Transparent/White/Black re-compositing with checkerboard preview; fix degenerate matte normalization & preserve existing alpha; track/cancel `removalJob`; IME insets.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/image/ImageOcrActivity.kt` & `tools/ocr/OfflineOcrEngine.kt`:**
  - Use `ToolImageDecoder`; make `ensureTessData()` atomic with full file-size check; return sealed `OcrResult` (catching init/native errors separately from empty text); call `tess.stop()` on cancel; recycle bitmap in `finally`; toast on empty Copy/Save; IME insets.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/image/PhotoQrScannerActivity.kt` + `activity_photo_qr_scanner*.xml`:**
  - Use `ToolImageDecoder` (`2400px` + fallback); composite onto `Color.WHITE`; enable `DecodeHintType.ALSO_INVERTED`; add 90°-rotated luminance fallback + `GlobalHistogramBinarizer` multi-code pass; add `ProgressBar`; clear stale state; main-thread `lastDecodedValues`; case-insensitive URL/URI actions + `ActivityNotFoundException` toast.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/image/PhotoCollageActivity.kt` & `CollageLayoutTemplates.kt` + `activity_photo_collage*.xml`:**
  - Use `ToolImageDecoder` + decode-failure warning; fix uniform outer/inner gutter math; add ≥2 templates for 5, 7, 9 photos; show template label, photo count, and remove/clear/reorder controls; add `ProgressBar`; `.coerceAtLeast(1)` in `centerCropRect`; debounce TV SeekBar + `isActive` check + TV focus styling.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ExifToolsActivity.kt` & `ExifPrivacyManager.kt` & `ExifRenameResolver.kt`:**
  - Introduce explicit `ExifCleanDestinationMode` (fixing in-place overwrite data loss on `"Save cleaned copies"` and unset custom folder).
  - Route SAF/Network picks & custom folder outputs through `ToolFileStagingHelper.publishOutputFiles(...)`.
  - Expand `GPS_ATTRIBUTES` + strip XMP GPS/location metadata; stop mislabeling HEIC/AVIF/JXL/BMP as RAW; notify MediaScanner & `indexingRepository`; toast on single-photo failure; guard `btnViewMap` with `try/catch`; fix `ExifThumbAdapter` ViewHolder race; wire `activity_exif_tools_tv.xml`.

### E. Video & Audio Tools (14 Tools)
- **`app/src/main/cpp/ffmpeg_jni.c` & `app/src/main/java/za/kilowatch/ultimatefilemanager/media/FFmpegMediaHelper.kt`:**
  - Overhaul `nativeTransformVideo` (auto-rotate `DISPLAYMATRIX`, real rescaled `filt_f->pts` + `fps=` filter, `atempo` audio filtergraph param, EOF decoder/filter flush, `EAGAIN` drain, `NV12`/`YUV420P` negotiation, `write_header_faststart()`, `frames_written > 0`).
  - Overhaul `nativeTrimMedia` (skip `ATTACHED_PIC`, `start_time` offset, video IDR keyframe start, unified `common_base_ts`, B-frame DTS safety, audio-only exact trim without `-0.5s` hack, `write_header_faststart()`, `packets_written > 0`).
  - Overhaul `nativeJoinVideos` (validate stream match vs. normalized transcode fallback with silent-audio padding, per-clip `start_time` normalization, fail on unreadable clip).
  - Overhaul `nativeVideoToGif` (`break` after `end_sec`, `palettegen`/`paletteuse` + `fps` + `scale` + `DISPLAYMATRIX` auto-rotate filtergraph, `start_time` offset, EOF flush, `frames_written > 0`).
  - Overhaul `nativeConvertAudio`, `nativeJoinAudio`, `nativeFilterAudio`, `nativeDenoiseAudio` (LAME VBR tag fix, universal decoder/Swr/filter/FIFO EOF flushes, AAC valid sample-rate clamping, Opus `AV_SAMPLE_FMT_FLTP`, RNNoise 480-sample dry delay buffer + sample clamping, `sample_rate <= 0` guard, NULL checks, `written > 0`, `write_header_faststart()`).
  - Add lightweight `nativeProbeMedia(path)` helper returning duration, width, height, fps, rotation, and hasAudio for accurate UI validation & duration display.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/video/VideoToolsActivity.kt` + `activity_video_tools*.xml`:**
  - Add `0.25×` speed preset; pass chained `atempo` audio filter when `!muteAudioOnSpeed`; probe & display duration/metadata; validate trim/GIF `start`/`end` + GIF duration cap; clamp single-file preselection; add clip reorder/remove UI for `vid_join`; fix TV focus (initial focus, Cancel focus, scrollable options, explicit Mute ON/OFF text); IME insets; clear x86 unsupported-ABI message.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tools/audio/AudioConvertActivity.kt` & `AudioToolsActivity.kt` + `activity_audio_*.xml`:**
  - Explicit `EXTRA_IS_VIDEO_TO_MP3` boolean; sync mobile format chip; disable bitrate for WAV/FLAC; add TV bitrate controls; fix failure toast (never `"This video has no audio track"` on audio inputs).
  - In `AudioToolsActivity`: probe & display duration for `aud_cut`; validate timestamps; prepend `aresample=44100` before `asetrate` + chain dual `atempo` for `aud_speed_pitch`; add `start_periods=1` + min-duration for `aud_remove_silence`; add reorder/remove UI for `aud_join`; set `keyProgressIncrement = 5` on TV speed SeekBar + TV focus styling; clamp single-file preselection; IME insets; clear x86 message.

### F. Existing UFM Utilities (4 Tools)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/scanner/DocumentScannerActivity.kt`:** Fix TV launch handling (proper message instead of `scanner_no_pages`), sanitize filename input, route `btnBack` through unsaved-pages check, `.use {}` cleanup, and RClone/TV upload support.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/GifCreatorActivity.kt` + `activity_gif_creator*.xml`:** Change `networkShareId` to `String?` and replace stub `uploadGifFile()` with `ToolFileStagingHelper.publishOutputFiles(...)`; add `"Add Images"` button; prevent duplicate `ItemTouchHelper`; use `ToolImageDecoder`; close stream & delete temp on error.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/VaultActivity.kt`:** Preserve unlock state / active jobs across rotation (with manifest `configChanges`) and initialize `EncryptedSharedPreferences` off main thread.

### G. Strings & Flavour Resource Sweep
- **`app/src/main/res/values/strings.xml` + `app/src/main/res/values-*/strings.xml` + `app/src/*/res/`:**
  - Fix `vid_rot_270` (`"270° CCW"` -> `"270° CW"`) and delete `vid_rot_270` from all non-English `values-*/strings.xml` per String Updates Rule.
  - Add missing localized strings (x86 unsupported ABI, Open File, TV Mute ON/OFF, PDF already/not encrypted, OCR engine error, blank-page count, all-blank warning, Resize/Crop/Trim validation, Watermark options, etc.).
  - Sweep `app/src/foss/res/` and `app/src/tv/res/` for any overridden resources; run `python -u translate_strings.py verify` at the end of `/implement`.

---

## Data Model
All pure-Kotlin models remain free of `android.util.Log` for plain-JUnit compatibility:
- `enum class ExifCleanDestinationMode { OVERWRITE_IN_PLACE, SAVE_COPY_SAME_DIR, SAVE_TO_CUSTOM_DIR }`
- `sealed class OcrResult { data class Success(val text: String, val wordCount: Int) : OcrResult(); object NoTextDetected : OcrResult(); data class Error(val message: String) : OcrResult() }`
- `enum class PdfLockOutcome { SUCCESS, ALREADY_ENCRYPTED, NOT_ENCRYPTED, WRONG_PASSWORD, INVALID_FILE, IO_ERROR }`
- `data class WatermarkConfig(val text: String, val opacity: Float, val angleDeg: Float, val colorRgb: Int, val style: WatermarkStyle)` (`CENTERED_DIAGONAL`, `TILED`, `CORNERS`)
- `data class MediaProbeInfo(val durationMs: Long, val width: Int, val height: Int, val fps: Float, val rotationDeg: Int, val hasAudio: Boolean)`

---

## Dependencies
- **Zero new third-party dependencies required.** All engines (`pdfbox-android:2.0.27.0`, `tesseract4android:4.9.0`, `onnxruntime-android:1.32.0`, `zxing:core:3.5.4`, `commonmark:0.24.0` + `commonmark-ext-gfm-tables`, `poi` + `poi-scratchpad`, `jxlcoder`, `heifcoder`, `androidx.exifinterface:1.4.2`, bundled FFmpeg 8.1.2, libmp3lame 3.100, Mozilla RNNoise) are already present in the repository. No `strings_policy.xml`, `UFMTerms.html`, `UFMPrivacyPolicy.html`, or `licenses.json` dependency onboarding changes are triggered.

---

## Test Plan
1. **Plain-JUnit Tests (`./gradlew testMobileGoogleDebugUnitTest`):**
   - `ToolsAudioVideoFilterTests`, `ToolsPdfEngineLogicTests`, `ToolsImageExifLogicTests`, `ToolOutputDestinationTest`, `ToolsHubUnitTests` — verifying pure logic, filter generation, XML escaping, range parsing, resize/gutter/target-size math, and destination modes.
2. **Build Verification (one variant at a time, never combined):**
   - `./gradlew assembleMobileGoogleDebug`
   - `./gradlew assembleTvGoogleDebug`
   - `./gradlew assembleMobileFossDebug`
   - `./gradlew assembleMobileGoogleRelease` + R8 analyzer check confirming >80% Optimization/Obfuscation/Shrinking scores and merged manifest inspection confirming `ai.onnxruntime.TelemetryInitializer` is absent.
3. **Per-Tool On-Device / Instrumented Verification (All 40 Tools):**
   - Execute `ToolsSuiteVerificationTest` + targeted ADB verification on connected device covering every single one of the **40 tools**, asserting real output content:
     - `vid_speed`: 2.0× clip duration ≈ 50% of input, 0.5× ≈ 200%, unmuted audio duration matches video.
     - `pdf_watermark`: rendered bitmap of output PDF has verified visible watermark pixels on standard, 2000pt image PDF, and 90°-rotated PDF.
     - `img_remove_location`: `"Save cleaned copies"` leaves original untouched and strips all GPS + XMP tags on copy.
     - All remaining 37 tools verified against their specific FRs and edge cases.
4. **Android TV D-Pad Verification:** Verify Focused (yellow + dark text), Selected/Checked (accent border + white text + focused toggle feedback), and Unfocused (frosted glass + white text) states on Android TV (`192.168.10.76:5555` / TV build).

---

## Risks & Mitigations
- **Risk: Native C++ (`ffmpeg_jni.c`) regression across 14 media tools** → **Mitigation:** Keep helper functions modular (`apply_displaymatrix_filter`, `flush_audio_pipeline`, `probe_media`), compile & test native changes early, and verify every video/audio tool with real output media probing.
- **Risk: R8 keep rule changes breaking release builds or dropping Play Console scores below 80%** → **Mitigation:** Use strictly surgical class/member rules (zero blanket wildcards), remove the existing PDFBox blanket wildcard, build `assembleMobileGoogleRelease`, and verify via `r8-analyzer` + real release APK smoke test of Background Remover and OCR.
- **Risk: Multi-agent parallel edits colliding in `/implement`** → **Mitigation:** Partition `/tasks` cleanly by file ownership (Track 1: Build/R8/Common Infra; Track 2: PDF Engine & PDF Activities; Track 3: Image Tools & EXIF; Track 4: Native `ffmpeg_jni.c` + Video/Audio Activities; Track 5: Existing Utilities & TV Polish), with `strings.xml` / translation sync consolidated in the final phase.
- **Risk: Stale translations after fixing `vid_rot_270`** → **Mitigation:** Explicitly delete modified key from all `app/src/main/res/values-*/strings.xml` files and run `python -u translate_strings.py verify` before final commit.
