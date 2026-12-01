# Implementation Plan: Full Adobe DNG & Camera RAW Image Parity

## Goals
Deliver full feature parity for **Adobe DNG (`.dng`)** — including standard DNG 1.0–1.5, DNG 1.6/1.7, lossy/JPEG-XL DNG, Apple ProRAW, Samsung Expert RAW, and 16-bit linear DNG — alongside broad parity for all **27 canonical camera RAW extensions** (`dng, cr2, cr3, crw, nef, nrw, arw, srf, sr2, raf, rw2, orf, pef, ptx, srw, x3f, erf, kdc, dcr, k25, mrw, mos, mef, 3fr, rwl, iiq, raw`) across Mobile and Android TV on Google Play, Amazon, and FOSS flavors, satisfying every requirement in [spec.md](file:///F:/Share/UFM/.plans/spec.md) and [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md).

---

## Architecture Overview

### 1. Unified Canonical RAW Extension Registry
Define a single `FileViewerRouter.RAW_EXTENSIONS` constant (27 extensions) included in `FileViewerRouter.IMAGE_EXTENSIONS`, replacing divergent ad-hoc RAW/image lists across `LocalThumbnailCacheManager`, `FilePropertiesBottomSheet`, `RecentFilesActivity`, `FlatViewAdapter`, `AnalyzerDuplicateAdapter`, `BookmarkFileCloner`, `TorrentFileSelectionAdapter`, `CustomIconManager`, `MusicTaggerActivity`, `FileTagsManager`, `DlnaMediaIndex`, and SQL `FileIndexDao`.

### 2. Pure-JVM TIFF/DNG Parser (`RawTiffParser.kt`)
Keep binary header inspection and TIFF IFD0 / `SubIFDs` (`0x014A`) preview-slice parsing in a pure-Kotlin object with **zero Android SDK imports and zero `android.util.Log` calls** (so plain-JUnit tests run without Robolectric or `isReturnDefaultValues`).
- Exposes a minimal `SeekableSource` interface (`readAt(offset: Long, buf: ByteArray, len: Int): Int`, `size(): Long`) implemented for local `RandomAccessFile`, SAF `ParcelFileDescriptor`, byte arrays (tests), and network `IRandomAccessFile` (SMB, SFTP, NFS, FTP, WebDAV, Cloud).
- `isDngHeader(bytes)` validates TIFF magic (`II*\0` or `MM\0*`) **and** verifies TIFF Tag `0xC612` (`DNGVersion`) in IFD0 so plain `.tif`/`.tiff` files are never misclassified as `.dng`.
- `findBestEmbeddedPreview(seekable)` locates the highest-resolution JPEG (`Compression in {6, 7}`) or JXL (`Compression == 52546`) preview slice in IFD0 / `SubIFDs` / EXIF IFD1 without reading the full RAW sensor payload.
- `readTiffDimensions(seekable)` extracts full-resolution sensor dimensions (`NewSubfileType == 0` / IFD0 `ImageWidth` & `ImageLength`).

### 3. 3-Tier + Fallback Decoding Pipeline (`DngDecodeHelper.kt`)
| Tier | Engine | Best For | Memory / Speed |
|---|---|---|---|
| **Tier 1** | **Pure-Kotlin TIFF/SubIFD Preview Extractor** (`RawTiffParser` + `BitmapFactory` / `JxlCoder` for JXL SubIFDs) | Local/SAF/Network thumbnails, instant previews | `< 5 ms`, minimal heap, works over `IRandomAccessFile` range reads |
| **Tier 2** | **Android Platform Decoder** (`ImageDecoder` API 28+ with `ALLOCATOR_SOFTWARE` & `setTargetSize` / `BitmapFactory` API 26–27) | Standard DNGs (OS-tuned, zero JNI overhead) | ~50–150 ms, capped at 2048px |
| **Tier 3** | **Native LibRaw v0.21.3+ (`libraw_jni`)** via CMake/NDK | ProRAW, DNG 1.6/1.7, 16-bit linear DNG, DNGs without embedded preview, and all non-DNG camera RAWs (CR2, CR3, NEF, ARW, RAF, ORF, RW2, etc.) | ~150–400 ms, `half_size = 1` for ≤2048px cap, direct `AndroidBitmap_lockPixels` |
| **Fallback** | **`FFmpegThumbnailHelper`** | Last-resort safety net on local non-SAF files | Existing |

- **`decodeForViewer(context, file, uri, maxDim = 2048)`**: Tier 2 (Platform) → Tier 3 (LibRaw full demosaic) → Tier 1 (SubIFD preview) → Fallback (FFmpeg).
- **`decodeForThumbnail(context, file, uri, maxDim = 512)`**: Tier 1 (SubIFD preview / EXIF IFD1) → Tier 3 (LibRaw `unpack_thumb`) → Tier 2 (Platform sampled) → Tier 3 (LibRaw `half_size = 1`) → Fallback (FFmpeg).
- **`readDimensions(context, file, safPath)`**: LibRaw `nativeGetDimensions` (no pixel unpack) → `androidx.exifinterface.media.ExifInterface` → `RawTiffParser.readTiffDimensions` → `BitmapFactory.inJustDecodeBounds`.

### 4. Vendored Native LibRaw (`app/src/main/cpp/libraw/` + `libraw_jni.cpp`)
- Vendored C/C++ source built via `app/src/main/cpp/CMakeLists.txt` (alongside existing `libnfs` and `ffmpeg_jni`) for all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) and all store flavors (`google`, `amazon`, `foss`).
- Compiled with C++17, `-O2`, `-fvisibility=hidden`, `-DUSE_ZLIB` (linked to NDK `z`), pthread via Android libc, and 16 KB page-size alignment (`-Wl,-z,max-page-size=16384`).
- Supports `nativeDecodeFromFd(fd, ...)` using `dup(fd)` / `fdopen` / custom `LibRaw_abstract_datastream` so **SAF/USB-OTG `ParcelFileDescriptor`s decode directly without copying 50 MB files to cache**.

### 5. Coil 3 Integration (`DngDecoder.kt`)
- Disk-backed (`sourceResult.source.file()`) — never calls `readByteArray()` on 50 MB RAWs.
- Routes `maxDim <= 512` to `decodeForThumbnail()` and larger requests to `decodeForViewer(maxDim = 2048)`.
- Registered in `UfmApplication.kt`, `ImageViewerActivity.kt`, and `SlideShowActivity.kt`.

---

## Files to Create

### `app/src/main/cpp/libraw/` — Vendored LibRaw v0.21.3+ C++ Source Tree
- **What:** Core LibRaw headers (`libraw/`) and sources (`src/`) supporting DNG 1.0–1.7, ProRAW, Expert RAW, linear DNG, CR2, CR3, NEF, NRW, ARW, RAF, ORF, RW2, PEF, SRW, 3FR, RWL, IIQ, etc.
- **Key details:** Dual-licensed `LGPL-2.1-or-later / CDDL-1.0` (FOSS-compatible).

### `app/src/main/cpp/libraw_jni.cpp` — Native LibRaw JNI Bridge
- **What:** Implements 4 JNI entry points for `DngNativeDecoder`:
  - `nativeDecodeThumbnail(path, maxDim)` → `libraw_unpack_thumb()`
  - `nativeDecodeFull(path, maxDim, halfSize)` → `libraw_open_file()` → `libraw_unpack()` → `libraw_dcraw_process()` (`use_camera_wb = 1`, `output_bps = 8`) → direct `AndroidBitmap_lockPixels` ARGB_8888 output scaled to `maxDim`
  - `nativeDecodeFromFd(fd, maxDim, thumbOnly)` → custom fd-backed `LibRaw_abstract_datastream` (zero full-file copy for SAF/USB-OTG)
  - `nativeGetDimensions(path, fd)` → `[rawWidth, rawHeight, iWidth, iHeight, flip]` without unpacking pixels

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DngNativeDecoder.kt` — Kotlin JNI Wrapper
- **What:** Loads `System.loadLibrary("raw_jni")` safely (catching `UnsatisfiedLinkError` so JVM unit tests and degraded environments never crash) and exposes safe Kotlin wrappers around the 4 native methods.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/RawTiffParser.kt` — Pure-JVM TIFF/DNG Parser
- **What:** Pure-Kotlin, zero-Android-import parser containing `SeekableSource`, `PreviewSlice`, `isDngHeader()`, `findBestEmbeddedPreview()`, and `readTiffDimensions()`.
- **Key details:** Directly unit-testable in plain JUnit against synthetic buffers and `F:\Share\UFM\images\sample1.dng`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DngDecodeHelper.kt` — Unified 3-Tier RAW/DNG Decoder
- **What:** Orchestrates Tier 1 (`RawTiffParser` + `BitmapFactory`/`JxlCoder`), Tier 2 (Platform `ImageDecoder`/`BitmapFactory`), Tier 3 (`DngNativeDecoder`), and Fallback (`FFmpegThumbnailHelper`), plus EXIF orientation correction, `writableOutputExtension()`, and `readDimensions()`.
- **Key details:** Provides `SeekableSource` adapters for `RandomAccessFile`, SAF `ParcelFileDescriptor`, and `IRandomAccessFile`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DngDecoder.kt` — Coil 3 Decoder for DNG & Camera RAW
- **What:** Coil 3 `Decoder` + `Decoder.Factory` matching `image/x-adobe-dng`, RAW MIME types, DNG TIFF header peek, or disk file extension in `FileViewerRouter.RAW_EXTENSIONS`.
- **Key details:** Uses `sourceResult.source.file()` (no full-file heap copy) and enforces 2048px cap.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/DngDecodeHelperTest.kt` — Plain JUnit Unit Tests
- **What:** Tests little-endian/big-endian DNG detection, plain-TIFF rejection, JPEG/PNG/corrupt rejection, synthetic SubIFD preview extraction via `SeekableSource`, real `F:\Share\UFM\images\sample1.dng` header + preview + dimension parsing, canonical `RAW_EXTENSIONS` completeness, `writableOutputExtension()`, and `ExifPrivacyManager.isWritableFormat()`.

---

## Files to Modify

### Native Build, R8 & Licensing
- **`app/src/main/cpp/CMakeLists.txt`** (lines 1–78): Change `project(nfs_jni C)` → `project(ufm_native C CXX)`; add `libraw` static target (C++17, `-O2`, `-fvisibility=hidden`, `-DUSE_ZLIB`) and `raw_jni` shared target linked to `libraw`, `z`, `jnigraphics`, `log` with `-Wl,-z,max-page-size=16384`.
- **`app/proguard-rules.pro`**: Add targeted JNI keep rule only (no blanket wildcards):
  ```proguard
  -keepclasseswithmembernames class za.kilowatch.ultimatefilemanager.viewer.DngNativeDecoder {
      native <methods>;
  }
  ```
- **`app/src/main/res/values/strings_policy.xml`**, **`WEBSITE/UFMTerms.html`**, **`URL/UFMTerms.html`**: Add LibRaw attribution entry matching existing `libnfs` format (`LGPL-2.1-or-later / CDDL-1.0`).

### Coil Registration, Viewer & Slideshow
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/FileViewerRouter.kt`** (lines 105–128): Define `val RAW_EXTENSIONS` (27 extensions), include it in `IMAGE_EXTENSIONS`, and verify external `ACTION_VIEW` fallback when MIME is `application/octet-stream` or `*/*` and URI/display name ends in any `RAW_EXTENSIONS`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt`** (~line 236): Register `add(DngDecoder.Factory())`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt`**:
  - (~line 92): Register `add(DngDecoder.Factory())`.
  - (lines 320–358): Use `DngDecodeHelper.writableOutputExtension(ext)` so RAW edits save as `*_edited.jpg` (95% JPEG) and show `R.string.raw_saved_as_jpg_notice`.
  - (lines 617–655): Replace SAF-unsafe `ExifInterface(file.absolutePath)` fallback with `DngDecodeHelper.decodeForViewer(this, file, resolvedUri, 2048)`; display accurate sensor dimensions from `DngDecodeHelper.readDimensions()` + format badge (`DNG` / RAW ext) in `txtInfo`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt`**:
  - (~line 231): Register `add(DngDecoder.Factory())`.
  - (lines 955–995): Apply the same `writableOutputExtension()` + `R.string.raw_saved_as_jpg_notice` fix.

### Thumbnails (Local, SAF, Network/Cloud & DocumentsProvider)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocalThumbnailCacheManager.kt`**:
  - (line 62): Point `RAW_EXTENSIONS = FileViewerRouter.RAW_EXTENSIONS`.
  - (lines 352–418): Route `ext in RAW_EXTENSIONS` to `DngDecodeHelper.decodeForThumbnail(context, file, safDocUri, THUMB_MAX_PX)`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt`** (lines 2679–2738): Delegate RAW thumbnail extraction to `DngDecodeHelper.decodeForThumbnail()`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailCacheManager.kt`** (lines 386–515):
  - Add dedicated `isRaw = ext in FileViewerRouter.RAW_EXTENSIONS` branch before the 5 MB `isImage` RAM buffer:
    1. If `isRandomAccessCapable`: open `IRandomAccessFile` → wrap in `DngDecodeHelper.SeekableSource` → `DngDecodeHelper.extractEmbeddedPreview(seekable, THUMB_MAX_PX)`.
    2. Fallback (stream-only shares or RAWs without embedded TIFF preview): stream to temp cache file up to **40 MB (Mobile)** / **20 MB (TV)**, decode via `DngDecodeHelper.decodeForThumbnail(context, tempFile, null, THUMB_MAX_PX)`, and always delete `tempFile` in `finally`. If exceeded or failed, return `null` (generic icon fallback).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/provider/UfmDocumentsProvider.kt`** (lines 760–793): Route `ext in FileViewerRouter.RAW_EXTENSIONS` to `DngDecodeHelper.decodeForThumbnail()`.

### File Properties & EXIF Tools
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FilePropertiesBottomSheet.kt`** (lines 418–470):
  - Include `FileViewerRouter.RAW_EXTENSIONS` in the line 419 dimensions guard.
  - Decode accurate sensor dimensions via `DngDecodeHelper.readDimensions(ctx, path, isSaf)`.
  - Ensure `"Adobe DNG image (.dng)"` / RAW format descriptions are shown.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/util/ExifPrivacyManager.kt`**:
  - Add `fun isWritableFormat(file: File): Boolean = file.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")`.
  - Guard `stripMetadata()` / `removeGps()` against non-writable RAW files and update `batchStripMetadata()` to skip RAW files cleanly and return the skipped count.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ExifToolsActivity.kt`** & **`app/src/main/res/layout/activity_exif_tools.xml`**:
  - Add an inline read-only banner (`cardRawReadOnlyNotice` / `txtRawReadOnlyNotice`, `visibility="gone"` by default) in `layoutInspect`.
  - When the selected file has `!ExifPrivacyManager.isWritableFormat(file)`: show the inline banner (`R.string.exif_write_unsupported_raw`) and visually disable `btnRemoveGpsSingle` and `btnWipeSingle` (`isEnabled = false`, `alpha = 0.45f`).
  - In Clean tab (`btnStartClean`), report skipped RAW files clearly in the completion summary.

### Media Conversion, Creation & Pickers
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageCompressActivity.kt`**: Decode `ext in FileViewerRouter.RAW_EXTENSIONS` via `DngDecodeHelper.decodeForViewer()`, and map `"Original format"` to `.jpg` for RAW inputs.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/util/PdfConverter.kt`** (lines 78–90): Decode `ext in FileViewerRouter.RAW_EXTENSIONS` via `DngDecodeHelper.decodeForViewer()` with EXIF rotation.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/GifCreatorActivity.kt`**: Decode RAW frames via `DngDecodeHelper.decodeForViewer()`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/billing/CustomIconManager.kt`** (line 86): Add `FileViewerRouter.RAW_EXTENSIONS` and decode via `DngDecodeHelper.decodeForThumbnail()`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/MusicTaggerActivity.kt`** (line 240): Add RAW extensions to cover picker and decode via `DngDecodeHelper.decodeForViewer()` before JPEG embedding.

### Indexing, Classification & DLNA
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/FileIndexDao.kt`** (lines 593 & 599): Add all 27 `RAW_EXTENSIONS` to `filterType = 1` (`IN (...)`) and `filterType = 7` (`NOT IN (...)`).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/recents/RecentFilesActivity.kt`** (line 1815): Include `FileViewerRouter.RAW_EXTENSIONS`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/flatview/FlatViewAdapter.kt`** (line 280): Use `FileViewerRouter.IMAGE_EXTENSIONS`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/AnalyzerDuplicateAdapter.kt`** (line 198): Include `FileViewerRouter.RAW_EXTENSIONS`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/util/BookmarkFileCloner.kt`** (line 106): Include `FileViewerRouter.RAW_EXTENSIONS` and decode bookmark thumbnails via `DngDecodeHelper`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/download/TorrentFileSelectionAdapter.kt`** (line 45): Include `FileViewerRouter.RAW_EXTENSIONS`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileTagsManager.kt`** (line 129): Allow EXIF keyword reading for `FileViewerRouter.RAW_EXTENSIONS`; keep tag writes strictly in the local Room DB.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaMediaIndex.kt`** (line 138): Add `"dng" to "image/x-adobe-dng"`, vendor MIME types (`cr2`, `cr3`, `nef`, `arw`, `orf`, `rw2`, `raf`, `pef`, `srw`), and `"image/x-raw"` for remaining `RAW_EXTENSIONS`.

### Strings & Changelog
- **`app/src/main/res/values/strings.xml`**: Add `exif_write_unsupported_raw`, `exif_batch_skipped_raw`, and `raw_saved_as_jpg_notice`.
- **`CHANGELOG.md`**: Add a single batched entry under the current top version header at the end of `/implement` (no version bump).

---

## Data Model
- **No Room database schema migration required:** `file_index` already stores lowercase `extension`; updating the SQL `IN (...)` / `NOT IN (...)` lists in `FileIndexDao.kt` immediately classifies existing indexed `.dng` and RAW files under Images.
- **New Kotlin value types / interfaces:**
  - `RawTiffParser.SeekableSource` (`readAt(offset: Long, buf: ByteArray, len: Int): Int`, `size(): Long`)
  - `RawTiffParser.PreviewSlice` (`offset: Long`, `length: Int`, `compression: Int`, `width: Int`, `height: Int`, `orientation: Int`)

---

## Dependencies
- **LibRaw v0.21.3+ (vendored C/C++ source in `app/src/main/cpp/libraw/`)**: Full camera RAW & DNG 1.0–1.7 decoding across all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) and all store flavors (`google`, `amazon`, `foss`), dual-licensed `LGPL-2.1-or-later / CDDL-1.0`.
- **Existing dependencies reused (no new Gradle artifacts):**
  - `io.coil-kt.coil3:coil` (`3.4.0`)
  - `androidx.exifinterface:exifinterface` (`1.4.2`)
  - `io.github.awxkee:jxl-coder` (`2.5.2`) — used for JPEG-XL compressed DNG SubIFD payloads (`Compression == 52546`)
  - NDK `z` (zlib), `jnigraphics`, `log`

---

## Test Plan
1. **JVM Unit Tests (`./gradlew testMobileGoogleDebugUnitTest --tests "*.DngDecodeHelperTest"`)**:
   - Little-endian (`II*\0`) and big-endian (`MM\0*`) DNG header detection + plain-TIFF rejection + corrupt/truncated input handling.
   - Synthetic TIFF IFD0 + `SubIFDs` JPEG/JXL preview extraction via `SeekableSource`.
   - Real-world verification against `F:\Share\UFM\images\sample1.dng` (6.37 MB): verifies `isDngHeader == true`, embedded preview extraction, and accurate dimension reading.
   - `FileViewerRouter.RAW_EXTENSIONS` (27 extensions) inclusion in `IMAGE_EXTENSIONS`, `writableOutputExtension()` mapping, and `ExifPrivacyManager.isWritableFormat()`.
2. **Native & Release Build Verification**:
   - `./gradlew assembleMobileGoogleRelease assembleTvGoogleRelease assembleMobileFossRelease`
   - Verify `licensee` passes on all flavors, 16 KB page alignment passes on `libraw_jni.so`, and R8 Optimization/Obfuscation/Shrinking scores remain `> 80%` using `r8-analyzer`.
3. **Manual Mobile & Android TV Verification Checklist**:
   - Open `sample1.dng`, ProRAW/DNG 1.6+, and camera RAWs in Viewer & Slideshow (local, SAF/USB-OTG, external "Open With").
   - Verify thumbnails on local, SAF, SMB/SFTP/NFS (range-read), and stream-only shares (40 MB Mobile / 20 MB TV cap).
   - Verify Draw/Crop saves `*_edited.jpg` with notice; EXIF Tools shows disabled buttons + inline banner; batch compress/PDF/GIF/icons/cover art/search/DLNA classify and process RAWs cleanly.

---

## Risks & Mitigations
- **LibRaw C++ compilation issues with NDK 28 / C++17 / 16 KB alignment** → Use `-std=c++17`, `-O2`, `-fvisibility=hidden`, `-DUSE_ZLIB`, `-Wl,-z,max-page-size=16384`, and verify all 4 ABIs compile cleanly via Gradle before wiring Kotlin callers.
- **JPEG-XL compressed DNG 1.6/1.7 (ProRAW / Lightroom)** → Detect TIFF `Compression == 52546` in `RawTiffParser` and decode via existing `JxlCoder` when LibRaw is built without `libjxl`, ensuring JXL-DNG still renders cleanly.
- **OOM on low-RAM Android TV devices** → Never call `readByteArray()` on RAW files; enforce 2048px viewer cap, 512px thumbnail cap, `half_size = 1` in LibRaw when downscaling, and 20 MB stream-only network cap on TV.
- **Plain `.tif`/`.tiff` regression** → Require TIFF Tag `0xC612` (`DNGVersion`) for DNG header matching so standard TIFF files are never hijacked.
- **R8 score degradation** → Use a single targeted `-keepclasseswithmembernames` JNI rule on `DngNativeDecoder` only; verify with `r8-analyzer`.
