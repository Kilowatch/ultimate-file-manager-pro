# Code Review: Full Adobe DNG & Camera RAW Image Parity

## Summary
Overall implementation quality is strong. The 3-tier decoding architecture cleanly separates pure-JVM TIFF/DNG parsing (`RawTiffParser.kt`), dynamically linked native LibRaw 0.22.3 JNI (`libraw.so` + `libraw_jni.so`), and Android platform/Coil 3 integration (`DngDecodeHelper.kt`, `DngDecoder.kt`), with zero compilation errors, 11/11 passing JVM unit tests (including real-world `images/sample1.dng`), a passing `assembleMobileGoogleRelease` R8 build across all 4 ABIs, and verified translations across all 17 locales. Review identified **0 Critical**, **1 Major**, **2 Minor**, and **1 Suggestion** findings.

## Findings

### 🔴 Critical
None.

### 🟠 Major
- **[app/src/main/cpp/libraw_jni.cpp:128, 154-165, 230]** Missing JNI `env->ExceptionCheck()` / `env->ExceptionClear()` guards after `Bitmap.createBitmap` and `NewByteArray` allocations — On low-RAM Android TV devices, if `Bitmap.createBitmap` or `NewByteArray` throws `OutOfMemoryError`, a pending JNI exception remains on `JNIEnv` if any subsequent JNI call is invoked before returning to Kotlin. — *Suggested fix: Check `if (env->ExceptionCheck()) { env->ExceptionClear(); return nullptr; }` immediately after `CallStaticObjectMethod` in `createAndroidBitmap()` and after `NewByteArray()` in `nativeExtractThumbJpeg()`, and explicitly `DeleteLocalRef` temporary class/config refs.*

### 🟡 Minor
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DngDecodeHelper.kt:186, 200, 212, 231, 245, 257, 273, 285, 301, 319]** Unnecessary `!!` non-null assertions on `file` after checking `localReadable` — Violates the Kotlin Correctness checklist (`prefer safe calls or local val`). — *Suggested fix: Replace `val localReadable = file != null && file.exists() && file.canRead()` with `val readableFile = file?.takeIf { it.exists() && it.canRead() }` and use `readableFile` directly with zero `!!` assertions.*
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DngDecodeHelper.kt:152, 160, 192, 206, 213, 237, 251, 258, 279, 296, 304, 312, 324]** Broad `catch (_: Throwable) {}` blocks can swallow coroutine `CancellationException` and hide diagnostic details — If a decode coroutine is cancelled mid-flight (e.g., user swipes rapidly in slideshow or scrolls fast in file browser), catching `Throwable` without rethrowing `CancellationException` delays cancellation. — *Suggested fix: Rethrow `kotlinx.coroutines.CancellationException` (or catch `Exception` + `OutOfMemoryError` explicitly) and log at `GoRoLog.d`.*

### 🔵 Suggestions
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/DngDecoder.kt:23]** Coil `sourceResult.source.file()` for `content://` SAF URIs — Calling `source.file()` on a `content://` URI causes Coil to stream the file into its disk cache before decoding. While this is heap-safe (no 50 MB RAM copy), adding a dedicated SAF `ParcelFileDescriptor` fast-path for `content://` DNGs in the future would also avoid the temporary disk write.

## Checklist Coverage
- **Kotlin Correctness:** 2 Minor findings in `DngDecodeHelper.kt` (`!!` assertions and `Throwable` catches). All other modified Kotlin files are clean.
- **Coroutines & Flow:** Clean (`lifecycleScope.launch(Dispatchers.IO)` + `withContext(Dispatchers.Main)` + `!isFinishing && !isDestroyed` / `isAdded` guards; zero `GlobalScope` or `runBlocking`).
- **XML Views, Layouts & UFMStandard:** Clean (`cardRawReadOnlyNotice` in `activity_exif_tools.xml` matches existing card tokens).
- **Android Lifecycle & Architecture:** Clean (zero concrete Activity casts in Fragments; zero Context/View leaks; `FileTagsManager.writeExifTags` stays read-only for RAWs).
- **Performance:** Clean (disk-backed Coil decoder, 2048px viewer cap, 512px thumbnail cap, `half_size = 1` downscaling, `IRandomAccessFile` range-read network preview extraction, 40 MB Mobile / 20 MB TV cap with guaranteed temp-file cleanup).
- **UFM Conventions, Flavours & R8:** Clean (targeted JNI keep rule only, zero blanket wildcards, flavour override sweep clean, LibRaw 0.22.3 dynamically linked as `libraw.so` + `libraw_jni.so` with 16 KB alignment and CDDL-1.0 / LGPL-2.1 attribution, translations verified).
- **Tests:** Clean (`RawTiffParser` has zero `android.util.Log` calls; 11/11 plain-JUnit tests pass including real `sample1.dng`; proved able to catch SubIFD orientation inheritance bug before going green).

## Verdict
**Approve with minor fixes** — Fixing the 1 Major JNI exception-handling guard (`libraw_jni.cpp`) and the 2 Minor Kotlin hygiene items (`DngDecodeHelper.kt`) is quick and strongly recommended before proceeding to `/securitycheck`.
