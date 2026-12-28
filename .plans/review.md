# Code Review: Tools Suite Full Audit & Remediation (T051)

## Summary
Audited all modified and newly created Kotlin, XML, C/C++, ProGuard, and Manifest files across Setup, Foundation, and Tracks A–E (40 tools). Security & R8 hygiene (`/securitycheck`) passed cleanly (ONNX telemetry provider removed, surgical JNI keeps, filename/path traversal sanitization, Vault Keystore moved off main thread). The review identified 3 Critical, 6 Major, and 5 Minor findings — all pre-approved for immediate remediation.

## Findings

### 🔴 Critical
1. **`app/src/main/cpp/ffmpeg_jni.c:1712, 1857, 2565, 3533, 3968`** — Uninitialized `AVChannelLayout in_ch;` on stack can crash `av_channel_layout_copy`/`av_channel_layout_default`. *Fix:* Initialize all 5 as `AVChannelLayout in_ch = {0};`.
2. **`app/src/main/cpp/ffmpeg_jni.c:2481-2484, 2958-2964`** — `yuv_f` dereferenced before NULL check. *Fix:* Guard field writes with `if (yuv_f)`.
3. **`app/src/test/java/za/kilowatch/ultimatefilemanager/tools/ToolsSuiteLogicUnitTests.kt`** — Used outdated `TargetSizeCalculator.findOptimalEncoding` and nested `ExifPrivacyManager.ExifCleanDestinationMode`. *Fix:* Use `TargetSizeCalculator.compressToTargetBytes` and top-level `ExifCleanDestinationMode`.

### 🟠 Major
1. **`VideoToolsActivity.kt:431-552` & `ToolOperationWorker.kt`** — `ToolJob` lambda captures `this@VideoToolsActivity` and uses `runBlocking`. *Fix:* Snapshot locals before `enqueue` and make `ToolJob.execute` a `suspend fun`.
2. **`PdfPasswordPromptHelper.kt:101-118`** — Off-main-thread `dialog.dismiss()` on cancellation and dismiss/resume ordering. *Fix:* Call `finishWith(pwd)` before `dialog.dismiss()` and run cancel dismiss on UI thread.
3. **`ToolFileStagingHelper.kt:423`** — `CancellationException` swallowed in `listRemoteFileNames`. *Fix:* Catch and rethrow `CancellationException`.
4. **`ToolImageDecoder.kt:94`** — Nullable `Bitmap.copy()` could NPE on OOM. *Fix:* Safe call `?.also { oriented.recycle() } ?: return null`.
5. **`app/src/main/res/values-*/strings.xml`** — Stale `vid_rot_270` translations remain in non-English locales. *Fix:* Delete `<string name="vid_rot_270">` from all `values-*/strings.xml`.
6. **`app/src/main/cpp/ffmpeg_jni.c:3022-3056`** — Repeated `a_graph` reallocation on every audio frame if init fails. *Fix:* Add `a_graph_failed` flag.

### 🟡 Minor
1. **`activity_exif_tools_tv.xml`** — Missing `scrollbars="vertical"` / `fadeScrollbars="true"` on `NestedScrollView` and TV focus backgrounds on CheckBoxes.
2. **`BackgroundRemoverEngine.kt:55-58`** — `tmpFile.delete()` called before reading `tmpFile.length()`.
3. **`PdfToolboxEngine.kt` / `BackgroundRemoverEngine.kt`** — Ensure bitmaps recycle in `try/finally`.

## Verdict
All findings applied immediately (pre-approved per `/tasks` & `/implement`).
