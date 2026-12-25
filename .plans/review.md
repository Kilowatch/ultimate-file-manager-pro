# Code Review: Tools Hub with Search Bar & Media/Document Tool Suite (Issue #98)

## Summary
Audited all 26 new/modified Kotlin files under `tools/**`, 24 Mobile/TV XML layouts, `app/src/main/cpp/CMakeLists.txt`, and the newly added native C/JNI functions in `app/src/main/cpp/ffmpeg_jni.c`. Core architecture, dual-layout structure, `attachBaseContext`/`enableEdgeToEdge`, Fragment Activity-cast hygiene, and `onDraw` allocation discipline are clean. Several Critical and Major issues were identified around native FFmpeg/JNI NULL checks & leaks, Bitmap swap-before-recycle lifecycle, `onDestroy()` cancellation, TV D-pad focus parity, and hardcoded strings — all pre-approved for immediate resolution.

## Findings

### 🔴 Critical
- **[ffmpeg_jni.c:1859,1966]** Unchecked `sws_getContext` NULL dereference before `sws_scale`.
- **[ffmpeg_jni.c:2319]** Unchecked `swr_alloc_set_opts2` / `swr_init` return values before `swr_get_out_samples`.
- **[ffmpeg_jni.c:2261]** `av_get_sample_fmt_name` may return `NULL` into `snprintf("%s")`.
- **[ffmpeg_jni.c:1513,1721,1917,2223,2393]** Missing `ReleaseStringUTFChars` on early return paths when only one of multiple JNI strings failed.
- **[BackgroundRemoverActivity.kt:94,129; PhotoCollageActivity.kt:108,120]** Recycling old `Bitmap` before replacing/clearing `ImageView` risks recycled-bitmap draw crash.
- **[BackgroundRemoverActivity.kt:148; ImageOcrActivity.kt:114; PhotoCollageActivity.kt:130]** Unhandled `IOException` on save coroutines; concurrent recycle risk on save.

### 🟠 Major
- **[ffmpeg_jni.c:1641,2155,1791]** Memory/FD leaks on error paths (`in_ctx` when `avformat_find_stream_info` fails; `enc_ctx` when `avformat_alloc_output_context2` fails).
- **[ffmpeg_jni.c:1648,1820,1437,2145,2295,2465,1538,1637,1759]** Unchecked NULL returns from `avformat_new_stream`, `av_audio_fifo_alloc`, `rnnoise_create`, `calloc`/`malloc`, `GetObjectArrayElement`, and `avfilter_graph_alloc`/`avfilter_inout_alloc`.
- **[ffmpeg_jni.c:1353,1363,2490]** Fixed 32 KB LAME `mp3buf` can overflow for large frames (`1.25 * n + 7200` required); negative `swr_get_out_samples` could wrap `size_t` in `malloc`.
- **[BackgroundRemoverActivity.kt; ImageOcrActivity.kt; PhotoQrScannerActivity.kt; PdfEditSignActivity.kt]** Preview bitmaps not tracked/recycled cleanly on reload or `onDestroy()`.
- **[AudioConvertActivity.kt; AudioToolsActivity.kt; VideoToolsActivity.kt; PdfPageToolsActivity.kt]** Missing `cancelFlag.set(true)` in `onDestroy()`.
- **[PdfToolboxEngine.kt:721]** `prepareUnencryptedTemp()` leaks temp file if `PDDocument.load`/`save` throws.
- **[PdfLockUnlockActivity.kt:84]** Unnecessary `!!` non-null assertion.
- **[activity_tools_hub_tv.xml; activity_background_remover_tv.xml; activity_photo_collage_tv.xml; ToolCatalog.kt]** TV search card lacks focus border highlight; TV background remover lacks background-fill buttons; TV collage lacks SeekBar labels; `PDF_EDIT_SIGN` should be marked `tvSupported = false` on TV.

### 🟡 Minor
- **[ffmpeg_jni.c]** Missing `movflags=+faststart` on MP4/M4A muxers; `total_us = 1` fallback can overflow 32-bit progress int; `nativeTrimMedia` should fall back to `pkt->dts` and break once past `end_sec`.
- **[activity_photo_collage*.xml; VideoToolsActivity.kt; PdfPageToolsActivity.kt; ToolOperationWorker.kt]** Hardcoded English strings instead of `strings.xml` resources.
- **[AudioToolsActivity.kt; VideoToolsActivity.kt; PdfMergeSplitActivity.kt; PdfEditSignActivity.kt]** Silent failure returns without user toast feedback.

### 🔵 Suggestions
- **[CMakeLists.txt:41-92]** Move `mp3lame` and `rnnoise` static targets inside the ARM ABI guard (`arm64-v8a`/`armeabi-v7a`) so x86 builds don't compile unused static libs.
- **[ToolsHubAdapter.kt]** Use `DiffUtil` instead of `notifyDataSetChanged()`.
- **[PhotoCollageActivity.kt]** Cancel previous in-flight preview render `Job` when cycling layouts.
- **[VideoToolsActivity.kt:241]** Clamp FFmpeg crop expressions with `min(...)` so portrait/landscape inputs never exceed source bounds.

## Verdict
Approve — all Critical, Major, Minor, and Suggestion findings have been resolved.
