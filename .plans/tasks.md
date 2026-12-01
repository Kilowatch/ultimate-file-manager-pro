# Task List: Full Adobe DNG & Camera RAW Image Parity

## Setup
- [x] [T001] [P] Vendor LibRaw v0.21.3+ C/C++ source tree (`src/` + `libraw/` headers) under `app/src/main/cpp/libraw/` — blocking foundation for native DNG 1.6/1.7, ProRAW, linear DNG, and camera RAW decoding.
- [x] [T002] [P] Update `app/src/main/cpp/CMakeLists.txt` (`project(ufm_native C CXX)`) to build static `libraw` (C++17, `-O2`, `-fvisibility=hidden`, `-DUSE_ZLIB`, Android libc pthreads) and shared `raw_jni` linked against `libraw`, `z`, `jnigraphics`, `log` with `-Wl,-z,max-page-size=16384` across all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`).
- [x] [T003] [P] Implement `app/src/main/cpp/libraw_jni.cpp` (`nativeDecodeThumbnail`, `nativeDecodeFull`, `nativeDecodeFromFd` via fd-backed `LibRaw_abstract_datastream`, and `nativeGetDimensions`) writing directly to Android `Bitmap` via `AndroidBitmap_lockPixels`.
- [x] [T004] Add targeted JNI keep rule for `za.kilowatch.ultimatefilemanager.viewer.DngNativeDecoder` (`native <methods>;`) in `app/proguard-rules.pro` (no blanket wildcards).
- [x] [T005] Add LibRaw (`LGPL-2.1-or-later / CDDL-1.0`) attribution to `app/src/main/res/values/strings_policy.xml`, `WEBSITE/UFMTerms.html`, and `URL/UFMTerms.html` (and verify `WEBSITE/UFMPrivacyPolicy.html` and `PolicyViewBuilder.kt` for any required entry).

## Foundation
- [x] [T006] [P] Define canonical 27-extension `FileViewerRouter.RAW_EXTENSIONS` (`dng, cr2, cr3, crw, nef, nrw, arw, srf, sr2, raf, rw2, orf, pef, ptx, srw, x3f, erf, kdc, dcr, k25, mrw, mos, mef, 3fr, rwl, iiq, raw`), include it in `FileViewerRouter.IMAGE_EXTENSIONS`, and verify external `ACTION_VIEW` routing for generic MIME types (`application/octet-stream`, `*/*`) when URI/display name ends in a RAW extension.
- [x] [T007] [P] Create pure-JVM `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/RawTiffParser.kt` (zero Android SDK imports, zero `android.util.Log`) implementing `SeekableSource`, `PreviewSlice`, `isDngHeader()` (requiring TIFF magic + Tag `0xC612` `DNGVersion` so plain TIFF is rejected), `findBestEmbeddedPreview()` (IFD0 + `SubIFDs` `0x014A` JPEG & JXL `Compression == 52546`), and `readTiffDimensions()`.
- [x] [T008] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DngNativeDecoder.kt` safely loading `raw_jni` (catching `UnsatisfiedLinkError`) and exposing Kotlin wrappers for thumbnail, full demosaic, fd decode, and dimension probing.
- [x] [T009] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DngDecodeHelper.kt` implementing the 3-tier + fallback `decodeForViewer(maxDim = 2048)` and `decodeForThumbnail(maxDim = 512)`, `extractEmbeddedPreview()` (with `SeekableSource` adapters for `RandomAccessFile`, SAF `ParcelFileDescriptor`, and `IRandomAccessFile`, plus `JxlCoder` for JXL SubIFDs), EXIF orientation rotation, `readDimensions()`, and `writableOutputExtension()`.
- [x] [T010] [P] Create disk-backed Coil 3 `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DngDecoder.kt` (`sourceResult.source.file()`, never `readByteArray()` into heap) handling `.dng` and all `FileViewerRouter.RAW_EXTENSIONS`, capped at 2048px.
- [x] [T011] Register `DngDecoder.Factory()` in `UfmApplication.kt` (~line 236), `ImageViewerActivity.kt` (~line 92), and `SlideShowActivity.kt` (~line 231).
- [x] [T012] Add new English string resources (`exif_write_unsupported_raw`, `exif_batch_skipped_raw`, `raw_saved_as_jpg_notice`) to `app/src/main/res/values/strings.xml`.

## Feature Implementation

### Viewer & Slideshow
- [x] [T013] Update `ImageViewerActivity.kt`: fix SAF-unsafe error fallback (lines 628–637) using `DngDecodeHelper.decodeForViewer()`, display accurate sensor dimensions + format badge in `txtInfo`, and update Draw/Crop save (lines 320–358) to use `writableOutputExtension()` → `*_edited.jpg` (95%) with `R.string.raw_saved_as_jpg_notice`.
- [x] [T014] Update `SlideShowActivity.kt`: update Draw/Crop save (lines 955–995) to use `writableOutputExtension()` → `*_edited.jpg` (95%) with `R.string.raw_saved_as_jpg_notice`.

### Thumbnails (Local, SAF, Network/Cloud & System Picker)
- [x] [T015] Update `LocalThumbnailCacheManager.kt`: point `RAW_EXTENSIONS = FileViewerRouter.RAW_EXTENSIONS` and route RAW thumbnail generation (lines 352–418) through `DngDecodeHelper.decodeForThumbnail()`.
- [x] [T016] Update `FileAdapter.kt` (lines 2679–2738) and `UfmDocumentsProvider.kt` (lines 760–793) to delegate RAW thumbnail extraction to `DngDecodeHelper.decodeForThumbnail()`.
- [x] [T017] [P] Update `NetworkThumbnailCacheManager.kt` (lines 386–515): add dedicated `isRaw` branch before the 5 MB `isImage` RAM buffer — use `IRandomAccessFile` wrapped in `SeekableSource` → `DngDecodeHelper.extractEmbeddedPreview()` on random-access shares, with a disk-backed temp file fallback capped at 40 MB (Mobile) / 20 MB (TV), always deleting `tempFile` in `finally` and falling back to a generic icon if exceeded/failed.

### Properties & EXIF Tools
- [x] [T018] Update `FilePropertiesBottomSheet.kt` (lines 418–470): include `FileViewerRouter.RAW_EXTENSIONS` in the dimensions guard, read sensor dimensions via `DngDecodeHelper.readDimensions()`, and display clear format labels (e.g., `"Adobe DNG image (.dng)"`).
- [x] [T019] Update `ExifPrivacyManager.kt`: add `isWritableFormat(file: File)` (`jpg, jpeg, png, webp`), guard single-file `stripMetadata()` / `removeGps()` against RAW files, and update `batchStripMetadata()` to skip non-writable RAW files gracefully and return the skipped count.
- [x] [T020] Update `app/src/main/res/layout/activity_exif_tools.xml` and `ExifToolsActivity.kt`: add inline read-only banner (`cardRawReadOnlyNotice` / `txtRawReadOnlyNotice`) in `layoutInspect`, visually disable `btnRemoveGpsSingle` and `btnWipeSingle` (`isEnabled = false`, `alpha = 0.45f`) when inspecting a RAW file, and report skipped RAW counts cleanly after batch Clean.

### Media Conversion, Creation & Pickers
- [x] [T021] Update `ImageCompressActivity.kt` to decode `FileViewerRouter.RAW_EXTENSIONS` via `DngDecodeHelper.decodeForViewer()` and map `"Original format"` output extension to `.jpg` for RAW inputs.
- [x] [T022] Update `PdfConverter.kt` (lines 78–90) and `GifCreatorActivity.kt` to decode RAW files via `DngDecodeHelper.decodeForViewer()` with EXIF orientation applied.
- [x] [T023] Update `CustomIconManager.kt` (line 86) and `MusicTaggerActivity.kt` (line 240) to accept `FileViewerRouter.RAW_EXTENSIONS` and decode via `DngDecodeHelper` before icon saving / JPEG cover embedding.

### Indexing, Classification & DLNA
- [x] [T024] Update `indexing/FileIndexDao.kt` (lines 593 & 599) to add all 27 `RAW_EXTENSIONS` to `filterType = 1` (Images `IN (...)`) and `filterType = 7` (Other `NOT IN (...)`).
- [x] [T025] Update remaining image classification lists to include `FileViewerRouter.RAW_EXTENSIONS`: `RecentFilesActivity.kt` (line 1815), `FlatViewAdapter.kt` (line 280), `AnalyzerDuplicateAdapter.kt` (line 198), `BookmarkFileCloner.kt` (line 106 + `DngDecodeHelper` thumbnail), `TorrentFileSelectionAdapter.kt` (line 45), and `FileTagsManager.kt` (line 129, EXIF read-only).
- [x] [T026] Update `server/DlnaMediaIndex.kt` (line 138) to add `"dng" to "image/x-adobe-dng"`, vendor MIME types (`cr2, cr3, nef, arw, orf, rw2, raf, pef, srw`), and `"image/x-raw"` for remaining `RAW_EXTENSIONS`.

## Polish & Testing
- [x] [T027] Sweep flavour resource source sets (`app/src/*/res/`, especially `app/src/foss/res/`) to verify no flavour override conflicts with modified `activity_exif_tools.xml`, `strings_policy.xml`, or `strings.xml`.
- [x] [T028] [P] Write JVM unit tests in `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/DngDecodeHelperTest.kt` covering: little/big-endian DNG detection, plain-TIFF rejection, corrupt/truncated input rejection, synthetic SubIFD extraction, real `F:\Share\UFM\images\sample1.dng` header/preview/dimension verification, canonical 27-extension `RAW_EXTENSIONS`, `writableOutputExtension()`, and `ExifPrivacyManager.isWritableFormat()` (confirming assertions catch defects before trusting a green pass).
- [x] [T029] [P] Run `./gradlew.bat testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.viewer.DngDecodeHelperTest"` and verify all unit tests pass.
- [x] [T030] [P] Build `assembleMobileGoogleRelease`, `assembleTvGoogleRelease`, and `assembleMobileFossRelease`; verify native `libraw_jni.so` compiles for all 4 ABIs with 16 KB page alignment, `licensee` passes and `res/raw/licenses.json` is up to date, and R8 Optimization/Obfuscation/Shrinking scores remain `> 80%` using `r8-analyzer`.
- [x] [T031] Update `CHANGELOG.md` with a single batched entry under the current top version header (`### Added` / `### Fixed`) with no version bump.
- [x] [T032] Run `python -u translate_strings.py verify` to sync translations.
